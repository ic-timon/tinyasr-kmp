import {WorkerClient,WorkerFailure} from "./client.mjs";
const require = (condition,message) => { if (!condition) throw new Error(message); };
const hashes = {
    wasm:"feaf674f85b66ff80243397f3c10f103d5eef92ffae277490601ea45af2eb0e7",
    asr:"93d31b5893148bc52012611ad0075fd84d1b51eee5b32bac8fca39fa1c8afdf3",
    vad:"f6f4407b41e05e277e7f5cfd9b9ae957b1dfe763c6076a934734c0b448e09b31",
    pcm:"06cc04ae48489b7b21000a2c3bfb6f21d687757791824dd16a5288998aaeed3f"
};
async function load(name) {
    const response = await fetch("/"+name);
    require(response.ok,"fixture unavailable");
    const bytes = await response.arrayBuffer();
    const hash = Array.from(new Uint8Array(await crypto.subtle.digest("SHA-256",bytes)),b=>b.toString(16).padStart(2,"0")).join("");
    require(hash===hashes[name],"fixture hash differs");
    return {bytes,sha256:hash};
}
async function rejected(promise, code) {
    try { await promise; } catch(e) {
        require(e instanceof WorkerFailure && e.code === code,"wrong typed rejection "+e.code+" "+e.message);
        return;
    }
    throw new Error("expected "+code+" rejection");
}
function packet(raw) { return raw === null ? [] : JSON.parse(raw); }
function rendered(units) { return units.map((u,i) => (i && !u.join ? " " : "")+u.text).join(""); }
function validUnits(units) {
    require(units.length > 0 && units.every(u => typeof u.text === "string" &&
        Number.isFinite(u.start) && Number.isFinite(u.end) && u.start >= 0 && u.end >= u.start),"invalid timed units");
}
async function main() {
    const pcmBlob=await load("pcm"), pcm=new Float32Array(pcmBlob.bytes);
    require(pcm.length===120640,"fixture frame count");
    const client = new WorkerClient(new URL("./worker.mjs",import.meta.url));
    const input=await load("wasm");
    const init=await client.init(input);
    require(input.bytes.byteLength===0 && init.abi===10 && init.memory==="unshared","actual ABI/transfer");
    // A normal integrity/protocol rejection must leave the owned worker usable.
    const asr=await load("asr"),vad=await load("vad");
    const invalid={bytes:new ArrayBuffer(1),sha256:"0".repeat(64)};
    await rejected(client.openModel(invalid,{bytes:new ArrayBuffer(1),sha256:"0".repeat(64)}),"model");
    let ticks=0;
    const heartbeat=setInterval(()=>ticks++,5);
    const openedPromise=client.openModel(asr,vad);
    await rejected(client.create(99,"live","en"),"protocol");
    const model=await openedPromise;
    require(asr.bytes.byteLength===0 && vad.bytes.byteLength===0 && model.languages.includes("en") && model.chunkMs===320,"model open");
    const slots=[];
    for(let i=0;i<9;i++) slots.push((await client.create(model.handle,"file","en")).handle);
    await rejected(client.openModel({bytes:new ArrayBuffer(1),sha256:"0".repeat(64)},
                                     {bytes:new ArrayBuffer(1),sha256:"0".repeat(64)}),"protocol");
    await rejected(client.create(model.handle,"file","en"),"protocol");
    for(const slot of slots) await client.cancel(slot);
    const live=(await client.create(model.handle,"live","en")).handle;
    await rejected(client.release(model.handle),"protocol");
    await rejected(client.push(live,new Float32Array([NaN])),"protocol");
    await rejected(client.finish(model.handle),"protocol");
    let confirmed=[], events=0, first=true, transferred=false;
    const liveTicks=ticks;
    for (let p=0;p<pcm.length;p+=1600) {
        const block=pcm.slice(p,Math.min(p+1600,pcm.length));
        const result=await client.push(live,block,{transfer:!first});
        if (first) { require(block.length===1600,"copy detached caller buffer"); first=false; }
        else { require(block.buffer.byteLength===0,"transfer retained caller buffer"); transferred=true; }
        for (const ev of packet(result.packet)) {
            events++; if(ev.type==="commit") confirmed.push(...ev.words);
            else if(ev.type==="replace") confirmed=ev.words;
        }
    }
    for (const ev of packet((await client.finish(live)).packet)) {
        events++; if(ev.type==="commit") confirmed.push(...ev.words);
        else if(ev.type==="replace") confirmed=ev.words;
    }
    validUnits(confirmed);
    require(transferred && events>0 && ticks>liveTicks,"no main-thread heartbeat during real live work");
    const liveHeartbeat=ticks-liveTicks;
    await rejected(client.finish(live),"protocol");
    await rejected(client.push(live,new Float32Array([0])),"protocol");
    await client.release(live);
    await rejected(client.release(live),"protocol");
    const file=(await client.create(model.handle,"file","en")).handle;
    const words=[];
    async function drain(finishing=false) {
        for(let i=0;i<128;i++) {
            const result=await client.next(file);
            if(result.packet===null) { require(result.drained===finishing,"wrong drain state"); return; }
            words.push(...packet(result.packet));
        }
        throw new Error("bounded drain exceeded");
    }
    for(let p=0;p<pcm.length;p+=1600) {
        const result=await client.push(file,pcm.slice(p,Math.min(p+1600,pcm.length)),{transfer:true});
        require(result.packet===null,"file push returned event");
        if(p===0) {
            await rejected(client.push(file,new Float32Array(1600)),"protocol");
            await rejected(client.finish(file),"protocol");
        }
        await drain();
    }
    await client.finish(file);
    await drain(true);
    validUnits(words);
    await rejected(client.next(file),"protocol");
    await client.release(file);
    // Cooperative between-command cancellation releases only this task.
    const cancelled=(await client.create(model.handle,"live","en")).handle;
    await client.push(cancelled,new Float32Array(1600));
    require((await client.cancel(cancelled)).cancelled,"cancel not acknowledged");
    await rejected(client.finish(cancelled),"protocol");
    const reused=(await client.create(model.handle,"file","en")).handle;
    await client.cancel(reused);
    await client.release(model.handle);
    require((await client.close()).closed,"graceful close not acknowledged");
    require((await client.close()).closed,"repeat close");
    await rejected(client.create(model.handle,"live","en"),"closed");
    clearInterval(heartbeat);
    // Actual hard termination of an in-flight asynchronous request. Does
    // not pretend an already-entered native call was cooperatively stopped.
    const terminated=new WorkerClient(new URL("./worker.mjs",import.meta.url));
    const pending=terminated.init(await load("wasm"));
    terminated.terminate();
    await rejected(pending,"terminated");
    await rejected(terminated.create(1,"live","en"),"closed");
    // Actual browser worker startup failure, not a fabricated TinyASR trap.
    const broken=new WorkerClient(new URL("./broken-worker.mjs",import.meta.url));
    await rejected(broken.request("init"),"worker");
    await rejected(broken.request("init"),"closed");
    const silent=new WorkerClient(new URL("./silent-worker.mjs",import.meta.url),{timeoutMs:250});
    await rejected(silent.request("init"),"timeout");
    await rejected(silent.request("init"),"closed");
    return {abi:init.abi, languages:model.languages, chunkMs:model.chunkMs,
        live:{events,units:confirmed.length,text:rendered(confirmed),heartbeat:liveHeartbeat},
        file:{units:words.length,text:rendered(words)},copyTransfer:true,ordinaryErrorRecovery:true,
        cooperativeCancel:true,gracefulClose:true,hardTermination:true,workerStartupFailure:true,silentTerminationTimeout:true,handleCap:true,fileDrainAdmission:true};
}
main().then(value=>globalThis.workerSmoke={ok:true,value},e=>globalThis.workerSmoke={ok:false,error:String(e)});
