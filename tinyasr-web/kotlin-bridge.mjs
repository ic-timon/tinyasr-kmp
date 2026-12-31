// Internal Kotlin/Wasm boundary. Application supplies the module/Worker
// URLs and all model resources; this file never fetches model bytes.
import {WorkerClient, WorkerFailure} from "./client.mjs";
import {BrowserModelStore} from "./model-store.mjs";

const WASM_SHA="feaf674f85b66ff80243397f3c10f103d5eef92ffae277490601ea45af2eb0e7";
const WASM_SIZE=885977;
const simdProbe = new Uint8Array([
    0,97,115,109,1,0,0,0, 1,5,1,96,0,1,123, 3,2,1,0,
    10,22,1,20,0,253,12,0,0,0,0,0,0,0,0,0,0,0,0,0,0,0,0,11
]);
function sameOrigin(url) {
    const value=new URL(url,globalThis.location.href);
    if(value.origin!==globalThis.location.origin || !["http:","https:"].includes(value.protocol))
        throw new WorkerFailure("unsupported","explicit same-origin Worker resource required");
    return value;
}
export function createHost(workerUrl,namespace,persistence,maxCacheBytes,timeoutMs) {
    if(typeof globalThis.Worker!=="function" || !globalThis.WebAssembly?.validate(simdProbe))
        throw new WorkerFailure("unsupported","browser requires Worker and Wasm SIMD128");
    const store=new BrowserModelStore({namespace,persistence,maxCacheBytes});
    let client;
    try {client=new WorkerClient(sameOrigin(workerUrl),{timeoutMs});}
    catch(e){store.close();throw e;}
    return {
        async call(op,data) {
            switch(op) {
                case "init": {
                    const source=data.source;
                    if(!(source instanceof Blob || source instanceof ArrayBuffer) ||
                        (source instanceof Blob ? source.size : source.byteLength)!==WASM_SIZE)
                        throw new WorkerFailure("invalid","invalid pinned Wasm byte size");
                    const bytes=source instanceof Blob?await source.arrayBuffer():source;
                    return client.init({bytes,sha256:WASM_SHA});
                }
                case "asset": return store.load(data.asset,data.source==null?null:()=>data.source);
                case "openLid": return client.openLid(data.lid,data.vad);
                case "detect": return client.detect(data.handle,data.pcm,data.candidates);
                case "open": return client.openModel(data.asr,data.vad,data.paragraph);
                case "create": return client.create(data.model,data.mode,data.language,data.beam,data.context);
                case "push": return client.push(data.handle,data.pcm,{transfer:true});
                case "next": return client.next(data.handle);
                case "finish": return client.finish(data.handle);
                case "release": return client.release(data.handle);
                case "close":
                    try{return await client.close();}finally{store.close();}
                default: throw new WorkerFailure("protocol","unknown Kotlin transport command");
            }
        }
    };
}
