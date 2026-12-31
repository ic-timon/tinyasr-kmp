// Internal ABI10 worker transport; no fetch, model discovery, mic or public SDK.
import "./abi.js";

const PREBUILT_SHA = "feaf674f85b66ff80243397f3c10f103d5eef92ffae277490601ea45af2eb0e7";
const MAX_BLOB = 64 * 1024 * 1024;
const MAX_PACKET = 4 * 1024 * 1024;
const MAX_PCM = 65536;
const decoder = new TextDecoder("utf-8", { fatal: true });
const encoder = new TextEncoder();
class OwnedError extends Error {
    constructor(code, message) { super(message); this.code = code; }
}
const protocol = message => { throw new OwnedError("protocol", message); };
const modelError = message => { throw new OwnedError("model", message); };
const requireProtocol = (ok, message) => { if (!ok) protocol(message); };
let api, lastId = 0, nextHandle = 1, busy = false, ended = false;
const handles = new Map();

const id = () => {
    if (!Number.isSafeInteger(nextHandle)) protocol("handle limit");
    return nextHandle++;
};
function handle(n, kind) {
    const h = Number.isSafeInteger(n) ? handles.get(n) : undefined;
    if (!h || (kind && h.kind !== kind)) protocol("unknown or wrong-kind handle");
    return h;
}
function memory(p, size) {
    const start = p >>> 0;
    if (!start || start % 16 || !Number.isSafeInteger(size) || size < 0 ||
        start > api.memory.buffer.byteLength || size > api.memory.buffer.byteLength - start)
        throw new WebAssembly.RuntimeError("invalid native allocation");
    return new Uint8Array(api.memory.buffer, start, size);
}
function allocated(bytes, block, lid = false) {
    const p = (lid ? api.tinylid_alloc(bytes.length) : api.tinyasr_alloc(bytes.length)) >>> 0;
    let safe = true;
    try {
        memory(p, bytes.length).set(bytes);
        return block(p, bytes.length);
    } catch (failure) {
        if (!(failure instanceof OwnedError)) safe = false;
        throw failure;
    } finally {
        // No further native calls after trap/unexpected execution failure;
        // terminate the entire realm instead of trusting native state.
        if (safe && p) (lid ? api.tinylid_dealloc : api.tinyasr_dealloc)(p, bytes.length);
    }
}
function text(p, bound = MAX_PACKET) {
    p >>>= 0;
    if (!p) return null;
    const buffer = new Uint8Array(api.memory.buffer);
    if (p >= buffer.length) throw new WebAssembly.RuntimeError("invalid native string");
    const end = Math.min(buffer.length, p + bound + 1);
    let stop = p;
    while (stop < end && buffer[stop] !== 0) stop++;
    if (stop === end) throw new WebAssembly.RuntimeError("unterminated native string");
    try { return decoder.decode(buffer.subarray(p, stop)); }
    catch (_) { throw new WebAssembly.RuntimeError("invalid native UTF-8"); }
}
const withError = block => allocated(new Uint8Array(512), (err, n) => {
    const p = block(err, n) >>> 0;
    if (!p) modelError(text(err, n - 1) || "native operation failed");
    return p;
});
async function checkedBlob(blob, expectedSha = null) {
    requireProtocol(blob && blob.bytes instanceof ArrayBuffer && blob.bytes.byteLength > 0 &&
        blob.bytes.byteLength <= MAX_BLOB && typeof blob.sha256 === "string" &&
        /^[a-f0-9]{64}$/.test(blob.sha256), "invalid bounded blob");
    if (expectedSha !== null && blob.sha256 !== expectedSha) modelError("unapproved Wasm bytes");
    const digest = Array.from(new Uint8Array(await crypto.subtle.digest("SHA-256", blob.bytes)),
        b => b.toString(16).padStart(2, "0")).join("");
    if (ended) protocol("worker stopped");
    if (digest !== blob.sha256) modelError("blob hash differs");
    return new Uint8Array(blob.bytes);
}
function ownedModel(m) {
    return handle(m, "model");
}
function task(n, finishing = false) {
    const h = handle(n);
    if (!["live","file"].includes(h.kind) || (!finishing && h.finished)) protocol("invalid task state");
    return h;
}
function freeTask(h) {
    if (h.kind === "live") api.tinyasr_session_free(h.pointer);
    else api.tinyasr_file_free(h.pointer);
}
function closeHandle(n) {
    const h = handle(n);
    if (h.kind === "model") {
        if ([...handles.values()].some(child => child.owner === n)) protocol("model has active task");
        api.tinyasr_free(h.pointer);
    } else if (h.kind === "lid") api.tinylid_free(h.pointer);
    else freeTask(h);
    handles.delete(n);
}
function closeAll() {
    for (const [n,h] of handles) if (["live","file"].includes(h.kind)) closeHandle(n);
    for (const [n] of handles) closeHandle(n);
}
function contextInput(context) {
    if(context==null) return {fields:[null,null,null],score:0};
    requireProtocol(context && typeof context==="object" && Number.isFinite(context.score) &&
        Number.isFinite(Math.fround(context.score)), "invalid context score");
    const fields=["title","description","caption"].map(key=>{
        const value=context[key];
        if(value==null) return null;
        requireProtocol(typeof value==="string" && value.length<=4096 && !value.includes("\0"),"invalid context field");
        // Reject lone UTF-16 surrogates before TextEncoder could replace them;
        // preserve valid U+FEFF and supplementary characters verbatim.
        for(let i=0;i<value.length;i++) {
            const c=value.charCodeAt(i);
            if(c>=0xd800 && c<=0xdbff) {
                const low=value.charCodeAt(++i);
                requireProtocol(low>=0xdc00 && low<=0xdfff,"invalid context Unicode");
            } else requireProtocol(c<0xdc00 || c>0xdfff,"invalid context Unicode");
        }
        const bytes=encoder.encode(value);
        requireProtocol(bytes.length<=4096,"invalid context UTF-8");
        const terminated=new Uint8Array(bytes.length+1); terminated.set(bytes);
        return terminated;
    });
    return {fields,score:context.score};
}
function contextPointers(fields,block) {
    const run=(i,args)=>i===fields.length?block(...args):fields[i]===null
        ?run(i+1,[...args,0]):allocated(fields[i],p=>run(i+1,[...args,p]));
    return run(0,[]);
}
async function dispatch(op, data) {
    requireProtocol(data && typeof data === "object", "invalid request data");
    if (op === "init") {
        requireProtocol(!api, "already initialized");
        const bytes = await checkedBlob(data.wasm, PREBUILT_SHA);
        // Existing reviewed ABI check; sidecar is supplied from the same SDK
        // development resource set. The actual inference instance is separate.
        const receipt = globalThis.checkTinyAsrWasm(bytes);
        const module = new WebAssembly.Module(bytes);
        api = new WebAssembly.Instance(module, { env: { now: () => performance.now() / 1000 } }).exports;
        return {...receipt,memoryBytes:api.memory.buffer.byteLength};
    }
    requireProtocol(!!api, "worker not initialized");
    if (op === "stats") {
        return {memoryBytes:api.memory.buffer.byteLength,models:[...handles.values()].filter(h=>h.kind==="model").length,
            tasks:[...handles.values()].filter(h=>["live","file"].includes(h.kind)).length};
    }
    if (op === "openModel") {
        requireProtocol(handles.size < 10 && [...handles.values()].filter(h => h.kind === "model").length < 2, "model or handle limit");
        const asr = await checkedBlob(data.asr), vad = await checkedBlob(data.vad);
        const paragraph = data.paragraph == null ? null : await checkedBlob(data.paragraph);
        requireProtocol(asr.length + vad.length + (paragraph?.length || 0) <= MAX_BLOB, "model byte budget exceeded");
        const p = allocated(asr, (a, an) => allocated(vad, (v, vn) =>
            withError((err,n) => api.tinyasr_load(a,an,v,vn,err,n))));
        try {
            // Model is private and has no children yet. Never mutate optional
            // paragraph configuration on a shared/active model.
            if (paragraph) allocated(paragraph,(ptr,n)=>allocated(new Uint8Array(512),(err,en)=>{
                if(api.tinyasr_set_para(p,ptr,n,err,en)!==1)
                    modelError(text(err,en-1)||"paragraph model rejected");
            }));
            const count = api.tinyasr_lang_count(p) >>> 0;
            if (!count || count > 4096) throw new WebAssembly.RuntimeError("invalid native language count");
            const languages = Array.from({length:count}, (_,i) => text(api.tinyasr_lang(p,i),128));
            if (languages.some(v => !v || !/^[A-Za-z0-9_-]{1,128}$/.test(v)) ||
                new Set(languages).size !== count) throw new WebAssembly.RuntimeError("invalid native languages");
            const h = id();
            handles.set(h, {kind:"model", pointer:p, languages});
            return {handle:h, languages, chunkMs:api.tinyasr_chunk_ms(p)};
        } catch (e) {
            // A native trap makes the whole realm unusable; no destructor calls.
            if (e instanceof OwnedError) api.tinyasr_free(p);
            throw e;
        }
    }
    if (op === "openLid") {
        requireProtocol(handles.size < 10 && ![...handles.values()].some(h=>h.kind==="lid"), "LID handle limit");
        const lid = await checkedBlob(data.lid), vad = await checkedBlob(data.vad);
        requireProtocol(lid.length + vad.length <= MAX_BLOB, "LID byte budget exceeded");
        const p = allocated(lid, (ptr,n) => api.tinylid_load(ptr,n) >>> 0, true);
        if (!p) modelError("invalid LID model");
        try {
            if (allocated(vad,(ptr,n)=>api.tinylid_set_vad(p,ptr,n),true)!==0) modelError("invalid LID VAD");
            const count=api.tinylid_num_languages(p)>>>0;
            if (!count || count>4096) throw new WebAssembly.RuntimeError("invalid LID class count");
            const classes=Array.from({length:count},(_,i)=>text(api.tinylid_language(p,i),128));
            if(classes.some(v=>!v || !/^[A-Za-z0-9_-]{1,128}$/.test(v)) || new Set(classes).size!==count)
                throw new WebAssembly.RuntimeError("invalid LID classes");
            const h=id(); handles.set(h,{kind:"lid",pointer:p});
            return {handle:h,classes};
        } catch(e) {
            if(e instanceof OwnedError) api.tinylid_free(p);
            throw e;
        }
    }
    if (op === "detect") {
        const h=handle(data.handle,"lid");
        requireProtocol(data.pcm instanceof Float32Array && data.pcm.buffer instanceof ArrayBuffer &&
            data.pcm.length>0 && data.pcm.length<=480000 &&
            Array.isArray(data.candidates) && data.candidates.length>0 && data.candidates.length<=4096 &&
            data.candidates.every(v=>typeof v==="string" && /^[A-Za-z0-9_-]{1,128}$/.test(v)), "invalid LID input");
        for(const v of data.pcm) requireProtocol(Number.isFinite(v)&&v>=-1&&v<=1,"invalid LID PCM");
        const names=encoder.encode(data.candidates.join(",")+"\0");
        requireProtocol(names.length<=4097,"LID candidates too large");
        const pcm=new Uint8Array(data.pcm.buffer,data.pcm.byteOffset,data.pcm.byteLength);
        return allocated(pcm,p=>allocated(names,c=>allocated(new Uint8Array(129),out=>
            allocated(new Uint8Array(4),prob=>{
                const rc=api.tinylid_detect(h.pointer,p,data.pcm.length,c,out,129,prob);
                const code=text(out,128);
                const probability=new DataView(api.memory.buffer).getFloat32(prob,true);
                if(rc!==0&&rc!==1&&rc!==-1) throw new WebAssembly.RuntimeError("invalid LID result");
                return {rc,code,probability:rc===1?probability:0};
            },true),true),true),true);
    }
    if (op === "create") {
        const m = ownedModel(data.model);
        requireProtocol(handles.size < 10 && ["live","file"].includes(data.mode) &&
            typeof data.language === "string" && m.languages.includes(data.language) &&
            Number.isInteger(data.beam) && data.beam >= 0 && data.beam <= 64, "invalid task options");
        const context=contextInput(data.context);
        const lang = encoder.encode(data.language + "\0");
        const p = allocated(lang, l => contextPointers(context.fields,(title,description,caption)=>{
            const ptr=withError((err,n) => data.mode === "live"
                ? api.tinyasr_session_new(m.pointer,l,api.tinyasr_clock(),data.beam,0,err,n)
                : api.tinyasr_file_new(m.pointer,l,data.beam,err,n));
            // Always set/clear only this new task, before any PCM.
            const set=data.mode==="live"?api.tinyasr_session_set_context:api.tinyasr_file_set_context;
            set(ptr,title,description,caption,context.score);
            return ptr;
        }));
        const h = id();
        handles.set(h, {kind:data.mode, pointer:p, owner:data.model, finished:false, drained:false, needsDrain:false});
        return {handle:h};
    }
    if (op === "push") {
        const h = task(data.handle);
        requireProtocol(h.kind !== "file" || !h.needsDrain, "file push requires prior next-until-null");
        requireProtocol(data.pcm instanceof Float32Array && data.pcm.buffer instanceof ArrayBuffer &&
            data.pcm.length > 0 && data.pcm.length <= MAX_PCM, "invalid PCM block");
        for (const value of data.pcm) requireProtocol(Number.isFinite(value) && value >= -1 && value <= 1, "invalid PCM sample");
        const bytes = new Uint8Array(data.pcm.buffer, data.pcm.byteOffset, data.pcm.byteLength);
        const packet = allocated(bytes, p => {
            if (h.kind === "live") return text(api.tinyasr_session_push(h.pointer,p,data.pcm.length));
            api.tinyasr_file_push(h.pointer,p,data.pcm.length);
            h.needsDrain = true;
            return null;
        });
        return {packet};
    }
    if (op === "next") {
        const h = task(data.handle, true);
        requireProtocol(h.kind === "file" && !h.drained, "invalid file drain state");
        const packet = text(api.tinyasr_file_next(h.pointer));
        if (packet === null) {
            if (h.finished) h.drained = true;
            else h.needsDrain = false;
        }
        return {packet, drained:h.drained};
    }
    if (op === "finish") {
        const h = task(data.handle);
        requireProtocol(h.kind !== "file" || !h.needsDrain, "file finish requires prior next-until-null");
        const packet = h.kind === "live" ? text(api.tinyasr_session_finish(h.pointer)) : (api.tinyasr_file_finish(h.pointer), null);
        h.finished = true;
        return {packet};
    }
    if (op === "cancel") {
        task(data.handle, true);
        closeHandle(data.handle);
        return {cancelled:true};
    }
    if (op === "release") {
        closeHandle(data.handle);
        return {released:true};
    }
    if (op === "close") {
        closeAll();
        return {closed:true};
    }
    protocol("unknown operation");
}
self.onmessageerror = () => {
    if (ended) return;
    ended = true;
    self.postMessage({id:0,type:"fatal",code:"protocol",message:"invalid worker message"});
    self.close();
};
self.onmessage = async event => {
    const request = event.data;
    if (ended) return;
    if (busy || !request || !Number.isSafeInteger(request.id) || request.id <= lastId ||
        typeof request.op !== "string") {
        // Never accept a second admission while a native call/async digest is
        // outstanding. A corrupted envelope is terminal, not recoverable.
        ended = true;
        self.postMessage({id:0, type:"fatal", code:"protocol", message:"invalid request envelope"});
        self.close();
        return;
    }
    busy = true; lastId = request.id;
    try {
        const value = await dispatch(request.op,request.data);
        if (ended) return;
        self.postMessage({id:request.id,type:"ok",value});
        if (request.op === "close") { ended=true; self.close(); }
    } catch (e) {
        if (ended) return;
        if (e instanceof OwnedError) self.postMessage({id:request.id,type:"error",code:e.code,message:e.message});
        else {
            ended = true;
            self.postMessage({id:request.id,type:"fatal",code:e instanceof WebAssembly.RuntimeError ? "trap" : "worker",
                message:"worker/native execution failed"});
            self.close();
        }
    } finally { busy=false; }
};
