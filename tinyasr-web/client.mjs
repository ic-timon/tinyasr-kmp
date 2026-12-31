// Internal explicit Worker transport for the future Kotlin facade.
export class WorkerFailure extends Error {
    constructor(code, message) { super(message); this.name="WorkerFailure"; this.code=code; }
}

export class WorkerClient {
    #worker; #pending = null; #id = 0; #ended = false; #timeoutMs;
    constructor(workerUrl,{timeoutMs=120000}={}) {
        if (!Number.isSafeInteger(timeoutMs) || timeoutMs < 1 || timeoutMs > 600000)
            throw new WorkerFailure("protocol","invalid worker timeout");
        this.#timeoutMs = timeoutMs;
        this.#worker = new Worker(workerUrl, {type:"module", name:"tinyasr-abi10"});
        this.#worker.onmessage = ({data}) => this.#receive(data);
        this.#worker.onerror = event => { event.preventDefault(); this.#abort("worker","worker failed"); };
        this.#worker.onmessageerror = () => this.#abort("worker","worker message failed");
    }
    #receive(data) {
        if (this.#ended) return;
        if (!data || (data.type !== "ok" && data.type !== "error" && data.type !== "fatal")) {
            this.#abort("worker","invalid worker response"); return;
        }
        const pending = this.#pending;
        if (data.type === "fatal") {
            this.#abort(data.code || "worker",data.message || "fatal worker"); return;
        }
        if (!pending || data.id !== pending.id) {
            this.#abort("worker","unmatched worker response"); return;
        }
        this.#pending = null;
        clearTimeout(pending.timer);
        if (data.type === "error") pending.reject(new WorkerFailure(data.code,data.message));
        else pending.resolve(data.value);
    }
    #abort(code, message) {
        if (this.#ended) return;
        this.#ended = true;
        this.#worker.terminate();
        const pending = this.#pending; this.#pending = null;
        if (pending) { clearTimeout(pending.timer); pending.reject(new WorkerFailure(code,message)); }
    }
    request(op,data={},transfer=[]) {
        if (this.#ended) return Promise.reject(new WorkerFailure("closed","worker closed"));
        if (this.#pending) return Promise.reject(new WorkerFailure("protocol","worker request already active"));
        if (!Number.isSafeInteger(this.#id+1)) return Promise.reject(new WorkerFailure("protocol","request limit"));
        return new Promise((resolve,reject) => {
            const id = ++this.#id;
            const timer = setTimeout(()=>this.#abort("timeout","worker request timed out"),this.#timeoutMs);
            this.#pending = {id,resolve,reject,timer};
            try { this.#worker.postMessage({id,op,data},transfer); }
            catch (_) {
                this.#pending = null;
                clearTimeout(timer);
                reject(new WorkerFailure("protocol","request not transferable"));
            }
        });
    }
    init(wasm) {
        if (!(wasm?.bytes instanceof ArrayBuffer)) return Promise.reject(new WorkerFailure("protocol","invalid Wasm buffer"));
        return this.request("init",{wasm},[wasm.bytes]);
    }
    openModel(asr,vad,paragraph=null) {
        if (!(asr?.bytes instanceof ArrayBuffer) || !(vad?.bytes instanceof ArrayBuffer) ||
            (paragraph!==null && !(paragraph?.bytes instanceof ArrayBuffer)))
            return Promise.reject(new WorkerFailure("protocol","invalid model buffers"));
        return this.request("openModel",{asr,vad,paragraph},[asr.bytes,vad.bytes,...(paragraph===null?[]:[paragraph.bytes])]);
    }
    openLid(lid,vad) {
        if (!(lid?.bytes instanceof ArrayBuffer) || !(vad?.bytes instanceof ArrayBuffer))
            return Promise.reject(new WorkerFailure("protocol","invalid LID buffers"));
        return this.request("openLid",{lid,vad},[lid.bytes,vad.bytes]);
    }
    detect(handle,pcm,candidates) {
        if (!(pcm instanceof Float32Array) || !(pcm.buffer instanceof ArrayBuffer) || pcm.length<1 || pcm.length>480000 ||
            pcm.byteOffset!==0 || pcm.byteLength!==pcm.buffer.byteLength)
            return Promise.reject(new WorkerFailure("protocol","invalid LID PCM"));
        return this.request("detect",{handle,pcm,candidates},[pcm.buffer]);
    }
    stats() { return this.request("stats"); }
    create(model,mode,language,beam=0,context=null) { return this.request("create",{model,mode,language,beam,context}); }
    push(handle,pcm,{transfer=false}={}) {
        if (!(pcm instanceof Float32Array) || !(pcm.buffer instanceof ArrayBuffer) ||
            pcm.length < 1 || pcm.length > 65536)
            return Promise.reject(new WorkerFailure("protocol","invalid PCM block"));
        if (transfer && (pcm.byteOffset !== 0 || pcm.byteLength !== pcm.buffer.byteLength))
            return Promise.reject(new WorkerFailure("protocol","transfer requires whole owned PCM buffer"));
        const snapshot = transfer ? pcm : pcm.slice();
        return this.request("push",{handle,pcm:snapshot},[snapshot.buffer]);
    }
    next(handle) { return this.request("next",{handle}); }
    finish(handle) { return this.request("finish",{handle}); }
    cancel(handle) { return this.request("cancel",{handle}); }
    release(handle) { return this.request("release",{handle}); }
    async close() {
        if (this.#ended) return {closed:true};
        // Wasm calls are synchronous inside the Worker: do not pretend a
        // graceful close message can interrupt an already admitted call.
        if (this.#pending) { this.#abort("terminated","worker closed during request"); return {closed:true,terminated:true}; }
        const result = await this.request("close");
        this.#abort("closed","worker closed");
        return result;
    }
    terminate() { this.#abort("terminated","worker terminated"); }
}
