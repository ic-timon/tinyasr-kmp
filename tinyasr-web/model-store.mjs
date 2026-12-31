// Internal explicit-source, decoded-content browser cache. No network API.
const PREFIX="tinyasr-model-cache-v1:";
const TABLE="blobs";
const MAX_ASSET=64*1024*1024;
const MAX_ENTRIES=128;
const shaPattern=/^[0-9a-f]{64}$/;

export class ModelStoreFailure extends Error {
    constructor(code,message) { super(message); this.name="ModelStoreFailure"; this.code=code; }
}
const fail=(code,message)=>{throw new ModelStoreFailure(code,message);};
function validPin(size,sha) {
    return Number.isSafeInteger(size) && size>0 && size<=MAX_ASSET && typeof sha==="string" && shaPattern.test(sha);
}
function pin(input) {
    if(!input) fail("invalid","invalid decoded model pin");
    const {name,sizeBytes,sha256,gzip:encoded}=input;
    if(!validPin(sizeBytes,sha256) || typeof name!=="string" ||
        !/^[a-zA-Z0-9][a-zA-Z0-9_.-]{0,159}$/.test(name)) fail("invalid","invalid decoded model pin");
    let gzip=null;
    if(encoded!=null) {
        const {sizeBytes,sha256}=encoded;
        if(!validPin(sizeBytes,sha256)) fail("invalid","invalid gzip model pin");
        gzip=Object.freeze({sizeBytes,sha256});
    }
    return Object.freeze({name,sizeBytes,sha256,gzip});
}
async function verify(bytes,expected) {
    if(!(bytes instanceof ArrayBuffer) || bytes.byteLength!==expected.sizeBytes)
        fail("corrupt","model byte size differs");
    if(!globalThis.crypto?.subtle) fail("unsupported","secure browser integrity API unavailable");
    const digest=Array.from(new Uint8Array(await crypto.subtle.digest("SHA-256",bytes)),
        b=>b.toString(16).padStart(2,"0")).join("");
    if(digest!==expected.sha256) fail("corrupt","model SHA256 differs");
}
function sourceSize(value) {
    if(value instanceof Blob) return value.size;
    if(value instanceof ArrayBuffer) return value.byteLength;
    fail("invalid","model source must supply Blob/File or owned ArrayBuffer");
}
async function ownedBytes(value,expected) {
    if(sourceSize(value)!==expected.sizeBytes) fail("corrupt","model source size differs");
    // Blob is immutable. An explicit ArrayBuffer source grants ownership;
    // transfer immediately instead of sharing a caller-mutable byte view.
    let bytes;
    try {bytes=value instanceof Blob ? await value.arrayBuffer() : structuredClone(value,{transfer:[value]});}
    catch(_) {fail("source","model bytes unavailable or not transferable");}
    await verify(bytes,expected);
    return bytes;
}
function bufferStream(bytes) {
    let offset=0;
    return new ReadableStream({pull(controller) {
        if(offset===bytes.byteLength) { controller.close(); return; }
        const n=Math.min(65536,bytes.byteLength-offset);
        controller.enqueue(new Uint8Array(bytes,offset,n)); offset+=n;
    }});
}
async function decode(source,asset,retainBlob) {
    if(!asset.gzip) {
        const bytes=await ownedBytes(source,asset);
        return {bytes,blob:retainBlob?(source instanceof Blob?source:new Blob([bytes])):null};
    }
    if(typeof DecompressionStream!=="function") fail("unsupported","gzip decoding unavailable");
    let encodedStream;
    if(source instanceof Blob) {
        await ownedBytes(source,asset.gzip); // immutable input; discard temporary digest buffer
        encodedStream=source.stream();
    } else encodedStream=bufferStream(await ownedBytes(source,asset.gzip));
    const stream=encodedStream.pipeThrough(new DecompressionStream("gzip"));
    const reader=stream.getReader(), bytes=new ArrayBuffer(asset.sizeBytes);
    const output=new Uint8Array(bytes);
    let offset=0, complete=false;
    try {
        for(;;) {
            const {done,value}=await reader.read();
            if(done) { complete=true; break; }
            if(!(value instanceof Uint8Array) || value.byteLength>output.length-offset)
                fail("corrupt","decoded model exceeds pinned size");
            output.set(value,offset); offset+=value.byteLength;
        }
    } catch(error) {
        if(error instanceof ModelStoreFailure) throw error;
        fail("corrupt","invalid gzip model");
    } finally {
        if(!complete) { try { await reader.cancel(); } catch(_) {} }
        reader.releaseLock();
    }
    if(offset!==output.length) fail("corrupt","decoded model size differs");
    await verify(bytes,asset);
    return {bytes,blob:retainBlob?new Blob([bytes]):null};
}
function openDatabase(factory,name) {
    return new Promise((resolve,reject)=>{
        let request,settled=false;
        const bad=()=>{if(!settled){settled=true;reject(new ModelStoreFailure("storage","model cache unavailable"));}};
        try { request=factory.open(name,1); } catch(_) {bad();return;}
        request.onupgradeneeded=()=>request.result.createObjectStore(TABLE);
        request.onblocked=bad; request.onerror=bad;
        request.onsuccess=()=>{
            if(settled) {request.result.close();return;}
            settled=true;resolve(request.result);
        };
    });
}
function transaction(db,mode,run) {
    return new Promise((resolve,reject)=>{
        let tx,result;
        const bad=()=>reject(new ModelStoreFailure("storage","model cache operation failed"));
        try {
            tx=db.transaction(TABLE,mode);
            tx.oncomplete=()=>resolve(result);
            tx.onerror=bad; tx.onabort=bad;
            run(tx.objectStore(TABLE),value=>{result=value;},tx);
        } catch(_) {try{tx?.abort();}catch(_){}bad();}
    });
}
const read=(db,key)=>transaction(db,"readonly",(store,done)=>{
    const request=store.get(key);request.onsuccess=()=>done(request.result);
});
const ownToken=record=>record && typeof record==="object"?record.token:undefined;
const evict=(db,key,observed)=>transaction(db,"readwrite",(store)=>{
    const request=store.get(key);
    request.onsuccess=()=>{
        // An independent tab may have replaced a corrupt entry meanwhile.
        // Never evict its newly committed token.
        if(request.result!==undefined && ownToken(request.result)===ownToken(observed)) store.delete(key);
    };
});
function write(db,asset,blob,capacity) {
    return transaction(db,"readwrite",(store,done)=>{
        let bytes=0,count=0;
        const cursor=store.openCursor();
        cursor.onsuccess=()=>{
            const row=cursor.result;
            if(row) {
                // Only inspect bounded metadata/Blob references; do not read
                // every model's bytes into JS memory to enforce capacity.
                if(row.key===asset.sha256) {done(false);return;}
                if(!(row.value?.blob instanceof Blob) || ++count>=MAX_ENTRIES ||
                    row.value.blob.size>capacity-bytes) {done(false);return;}
                bytes+=row.value.blob.size;row.continue();return;
            }
            if(blob.size>capacity-bytes) {done(false);return;}
            const token=Array.from(crypto.getRandomValues(new Uint8Array(16)),b=>b.toString(16).padStart(2,"0")).join("");
            store.add({token,sizeBytes:asset.sizeBytes,sha256:asset.sha256,blob},asset.sha256);
            done(true);
        };
    });
}

/** Optional per-origin cache, only the explicitly selected own namespace.
 * One operation at a time; caller chooses source and storage policy. */
export class BrowserModelStore {
    #name; #factory; #policy; #capacity; #db; #busy=false; #closed=false; #state;
    constructor({namespace,persistence="prefer",maxCacheBytes=256*1024*1024,indexedDB}={}) {
        if(typeof namespace!=="string" || !/^[a-zA-Z0-9_-]{1,64}$/.test(namespace) ||
            !["prefer","required","none"].includes(persistence) ||
            !Number.isSafeInteger(maxCacheBytes) || maxCacheBytes<1 || maxCacheBytes>512*1024*1024)
            fail("invalid","invalid browser model cache options");
        this.#name=PREFIX+namespace;this.#policy=persistence;this.#capacity=maxCacheBytes;
        try{this.#factory=indexedDB===undefined?globalThis.indexedDB:indexedDB;}catch(_){this.#factory=null;}
        this.#state=persistence==="none"?{mode:"memoryless",reason:"disabled"}:{mode:"unopened"};
    }
    get capability() {return {...this.#state};}
    async #database() {
        if(this.#state.mode==="memoryless") return null;
        if(this.#db) return this.#db;
        try {
            if(!this.#factory) fail("storage","IndexedDB unavailable");
            const db=await openDatabase(this.#factory,this.#name);
            this.#db=db;this.#state={mode:"persistent"};
            db.onversionchange=()=>{
                db.close();
                if(this.#db===db){this.#db=null;this.#state={mode:"unopened"};}
            };
            return db;
        } catch(error) {return this.#fallback(error);}
    }
    #fallback(error) {
        this.#db?.close();this.#db=null;
        if(this.#policy==="required") {this.#state={mode:"unopened"}; throw error;}
        this.#state={mode:"memoryless",reason:"unavailable"};
        return null;
    }
    async #operation(block) {
        if(this.#closed) fail("closed","model cache closed");
        if(this.#busy) fail("protocol","model cache operation already active");
        this.#busy=true;
        try{return await block();}finally{this.#busy=false;}
    }
    /** Source is explicitly provided by the host, never inferred or fetched.
     * Corrupt cache rejects this call even if a source was offered; the host
     * must request another load to repair it. */
    async load(descriptor,source=null) {
        const asset=pin(descriptor);
        if(source!==null && typeof source!=="function") fail("invalid","invalid model source");
        return this.#operation(async()=>{
            let db=await this.#database(),record;
            if(db) {
                try {record=await read(db,asset.sha256);}
                catch(error){db=this.#fallback(error);}
                if(record!==undefined) {
                    try {
                        if(!record || record.sha256!==asset.sha256 || record.sizeBytes!==asset.sizeBytes ||
                            !(record.blob instanceof Blob) || typeof record.token!=="string")
                            fail("corrupt","invalid cached model record");
                        const bytes=await ownedBytes(record.blob,asset);
                        return {bytes,sha256:asset.sha256,sizeBytes:asset.sizeBytes,cache:"hit"};
                    } catch(error) {
                        // Do not automatically refetch on corruption.
                        try {await evict(db,asset.sha256,record);} catch(storageError){try{this.#fallback(storageError);}catch(_) {}}
                        if(error instanceof ModelStoreFailure) throw error;
                        fail("corrupt","cached model read failed");
                    }
                }
            }
            if(!source) fail("missing","model content not cached; explicit source required");
            let value;
            try{value=await source(asset);}
            catch(_){fail("source","model source failed");}
            const {bytes,blob}=await decode(value,asset,!!db && asset.sizeBytes<=this.#capacity);
            let stored=false;
            if(db && blob) {
                try {stored=await write(db,asset,blob,this.#capacity);}
                catch(error){this.#fallback(error);}
            }
            return {bytes,sha256:asset.sha256,sizeBytes:asset.sizeBytes,cache:stored?"stored":"uncached"};
        });
    }
    async clear() {
        return this.#operation(async()=>{
            const db=await this.#database();
            if(!db) return {cleared:false};
            try{await transaction(db,"readwrite",store=>{store.clear();});return {cleared:true};}
            catch(error){this.#fallback(error);return {cleared:false};}
        });
    }
    close() {
        if(this.#busy) fail("protocol","model cache operation already active");
        if(this.#closed)return;
        this.#closed=true;this.#db?.close();this.#db=null;this.#state={mode:"closed"};
    }
}

export const BrowserModelSource=Object.freeze({
    // The Blob/File is immutable. No names, URL interpretation or fetching.
    fromBlob(blob) {if(!(blob instanceof Blob))fail("invalid","expected model Blob");return async()=>blob;},
    // Source grants the store one owned buffer, detached when consumed.
    fromOwnedBytes(bytes) {if(!(bytes instanceof ArrayBuffer))fail("invalid","expected owned model bytes");return async()=>bytes;}
});
