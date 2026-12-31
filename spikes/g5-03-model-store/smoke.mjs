import {WorkerClient} from "./client.mjs";
import {BrowserModelStore,BrowserModelSource,ModelStoreFailure} from "./model-store.mjs";
const require=(condition,message)=>{if(!condition)throw new Error(message)};
const ASR={name:"en-es-it-pt.tzf.gz",sizeBytes:36923569,sha256:"93d31b5893148bc52012611ad0075fd84d1b51eee5b32bac8fca39fa1c8afdf3",
    gzip:{sizeBytes:32201841,sha256:"7f2dcfcf16abd076769291aff538afa48ae08697c1ec69b90c7b9896f28b2e20"}};
const VAD={name:"silero_vad.onnx.gz",sizeBytes:2204103,sha256:"f6f4407b41e05e277e7f5cfd9b9ae957b1dfe763c6076a934734c0b448e09b31",
    gzip:{sizeBytes:1936861,sha256:"4f4fd094f7d05a852d037c5c190c91fd2c0b87047f4f788da63ad7322e7fbc13"}};
const WASM="feaf674f85b66ff80243397f3c10f103d5eef92ffae277490601ea45af2eb0e7";
let sourceCalls=0;
async function local(name) {
    const response=await fetch("/"+name);
    require(response.ok,"explicit local source unavailable");
    return response.blob();
}
const source=name=>async()=>{sourceCalls++;return local(name)};
async function rejected(promise,code) {
    try{await promise;}catch(error){
        require(error instanceof ModelStoreFailure && error.code===code,"wrong cache rejection "+error.code+" "+error.message);
        return;
    }
    throw new Error("expected "+code);
}
async function digest(bytes) {
    return Array.from(new Uint8Array(await crypto.subtle.digest("SHA-256",bytes)),b=>b.toString(16).padStart(2,"0")).join("");
}
async function inference(store,input,cold) {
    const asr=await store.load(ASR,cold?source("asr-gzip"):null);
    const vad=await store.load(VAD,cold?source("vad-gzip"):null);
    require(asr.cache===(cold?"stored":"hit") && vad.cache===(cold?"stored":"hit"),"wrong cold/hot cache state");
    const client=new WorkerClient(new URL("./worker.mjs",import.meta.url));
    try {
        const wasm=(await local("wasm")); const init=await client.init({bytes:await wasm.arrayBuffer(),sha256:WASM});
        const model=await client.openModel(asr,vad);
        require(asr.bytes.byteLength===0 && vad.bytes.byteLength===0,"owned model buffers not transferred");
        const loaded=await client.stats();
        require(loaded.models===1 && loaded.tasks===0 && loaded.memoryBytes>init.memoryBytes,"model did not exercise memory growth");
        const file=(await client.create(model.handle,"file","en")).handle;
        const words=[];
        let blocks=0;
        async function drain(finishing=false) {
            for(let i=0;i<128;i++) {
                const result=await client.next(file);
                if(result.packet===null){require(result.drained===finishing,"wrong drain state");return}
                words.push(...JSON.parse(result.packet));
            }
            throw new Error("bounded drain exceeded");
        }
        for(let offset=0;offset<input.length;offset+=1600) {
            const before=input.slice(offset,Math.min(offset+1600,input.length));
            await client.push(file,before,{transfer:true});
            require(before.buffer.byteLength===0,"PCM transfer not detached");
            await drain();blocks++;
        }
        await client.finish(file);await drain(true);
        require(words.length===17 && words.every(w=>typeof w.text==="string"&&
            Number.isFinite(w.start)&&Number.isFinite(w.end)&&w.start>=0&&w.end>=w.start),"actual timed units invalid");
        const after=await client.stats();
        await client.release(file);await client.release(model.handle);
        const released=await client.stats();
        require(released.models===0 && released.tasks===0,"native handles remain");
        await client.close();
        return {words,blocks,initialMemory:init.memoryBytes,loadedMemory:loaded.memoryBytes,
            afterMemory:after.memoryBytes,releasedMemory:released.memoryBytes};
    } finally {await client.close();}
}
function corruptOwnVAD(namespace) {
    return new Promise((resolve,reject)=>{
        const open=indexedDB.open("tinyasr-model-cache-v1:"+namespace,1);
        open.onerror=()=>reject(open.error);
        open.onsuccess=()=>{
            const db=open.result,tx=db.transaction("blobs","readwrite");
            // Same declared size, different actual bytes: exercise SHA check.
            tx.objectStore("blobs").put({token:"test-corrupt",sizeBytes:VAD.sizeBytes,sha256:VAD.sha256,
                blob:new Blob([new Uint8Array(VAD.sizeBytes)])},VAD.sha256);
            tx.oncomplete=()=>{db.close();resolve()};
            tx.onabort=()=>{db.close();reject(tx.error)};
        };
    });
}
async function main(){
    const pcm=await (await local("pcm")).arrayBuffer();
    require(await digest(pcm)==="06cc04ae48489b7b21000a2c3bfb6f21d687757791824dd16a5288998aaeed3f","PCM pin");
    const input=new Float32Array(pcm);
    require(input.length===120640,"PCM frames");
    const namespace="cache-smoke";
    let store=new BrowserModelStore({namespace,persistence:"required"});
    await store.clear();
    const cold=await inference(store,input,true);
    require(store.capability.mode==="persistent"&&sourceCalls===2,"cold source invocations");
    store.close();
    // Reopen separate store and Worker. Same browser origin/IDB, no source.
    store=new BrowserModelStore({namespace,persistence:"required"});
    const hot=await inference(store,input,false);
    require(JSON.stringify(cold.words)===JSON.stringify(hot.words)&&sourceCalls===2,"hot same-mode result differs or fetched source");
    const shared=await store.load({...VAD,name:"other-pack-vad"},()=>{throw new Error("shared content refetched")});
    require(shared.cache==="hit","content SHA did not share across descriptor names");
    await corruptOwnVAD(namespace);
    await rejected(store.load(VAD,source("vad-gzip")),"corrupt");
    require(sourceCalls===2,"corrupt hit silently fetched");
    await rejected(store.load(VAD),"missing");
    const repaired=await store.load(VAD,source("vad-gzip"));
    require(repaired.cache==="stored" && sourceCalls===3,"explicit repair failed");
    require((await store.load(ASR)).cache==="hit","unrelated ASR entry removed");
    // Explicit own clear must not remove another namespace's content.
    const sentinelBytes=new TextEncoder().encode("sentinel").buffer;
    const small={name:"sentinel",sizeBytes:sentinelBytes.byteLength,sha256:await digest(sentinelBytes)};
    const other=new BrowserModelStore({namespace:"cache-smoke-other",persistence:"required"});
    await other.clear();
    await other.load(small,BrowserModelSource.fromBlob(new Blob([sentinelBytes])));
    require((await store.clear()).cleared,"own clear failed");
    await rejected(store.load(ASR),"missing");
    await rejected(store.load(VAD),"missing");
    require((await other.load(small)).cache==="hit","own clear escaped namespace");
    await other.clear();other.close();store.close();
    const fallback=new BrowserModelStore({namespace:"no-idb",persistence:"prefer",indexedDB:null});
    const buffer=sentinelBytes.slice(0);
    const uncached=await fallback.load(small,BrowserModelSource.fromOwnedBytes(buffer));
    require(buffer.byteLength===0&&uncached.cache==="uncached"&&fallback.capability.mode==="memoryless","fallback/ownership");
    await rejected(fallback.load(small),"missing");fallback.close();
    const required=new BrowserModelStore({namespace:"no-idb",persistence:"required",indexedDB:null});
    await rejected(required.load(small,()=>{throw new Error("should not be fetched")}),"storage");required.close();
    const capped=new BrowserModelStore({namespace:"capacity",persistence:"required",maxCacheBytes:1});
    await capped.clear();
    require((await capped.load(small,BrowserModelSource.fromBlob(new Blob([sentinelBytes])))).cache==="uncached","capacity exceeded");
    await rejected(capped.load(small),"missing");
    await rejected(capped.load({...small,sizeBytes:64*1024*1024+1},()=>{throw new Error("oversized source invoked")}),"invalid");
    await capped.clear();capped.close();
    const gzipStore=new BrowserModelStore({namespace:"gzip-negative",persistence:"none"});
    const packed=await new Response(new Blob([sentinelBytes]).stream().pipeThrough(new CompressionStream("gzip"))).blob();
    const gzip={sizeBytes:packed.size,sha256:await digest(await packed.arrayBuffer())};
    await rejected(gzipStore.load({...small,gzip:{...gzip,sha256:"0".repeat(64)}},BrowserModelSource.fromBlob(packed)),"corrupt");
    await rejected(gzipStore.load({...small,sha256:"0".repeat(64),gzip},BrowserModelSource.fromBlob(packed)),"corrupt");
    gzipStore.close();
    const text=cold.words.map((w,i)=>(i&&!w.join?" ":"")+w.text).join("");
    const summary=({words, ...rest})=>({...rest,units:words.length});
    return {abi:10,cold:summary(cold),hot:summary(hot),text,sourceCalls,
        sameModeEqual:true,sharedHit:true,corruptRejected:true,explicitRepair:true,ownClear:true,
        fallback:true,requiredUnavailable:true,ownedTransfer:true,capacityBound:true,encodedDecodedRejection:true};
}
main().then(value=>globalThis.workerSmoke={ok:true,value},error=>globalThis.workerSmoke={ok:false,error:String(error)});
