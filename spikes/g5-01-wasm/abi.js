// Exact pinned single-thread web C ABI; deliberately no Worker, model or network.
globalThis.checkTinyAsrWasm = function (bytes) {
    const functions = [
        "tinyasr_alloc", "tinyasr_clock", "tinyasr_dealloc",
        "tinyasr_chunk_ms", "tinyasr_file_finish", "tinyasr_file_free",
        "tinyasr_file_lang", "tinyasr_file_new", "tinyasr_file_next",
        "tinyasr_file_position", "tinyasr_file_progress", "tinyasr_file_push",
        "tinyasr_file_set_context", "tinyasr_free", "tinyasr_lang",
        "tinyasr_lang_count", "tinyasr_load", "tinyasr_load_file",
        "tinyasr_session_finish", "tinyasr_session_free", "tinyasr_session_lang",
        "tinyasr_session_new", "tinyasr_session_push", "tinyasr_session_set_context",
        "tinyasr_set_para", "tinyasr_set_para_file", "tinyasr_set_parallel_for",
        "tinyasr_set_threads", "tinyasr_version",
        "tinylid_alloc", "tinylid_dealloc", "tinylid_detect", "tinylid_free",
        "tinylid_language", "tinylid_load", "tinylid_log_mel", "tinylid_num_languages",
        "tinylid_predict", "tinylid_predict_parallel", "tinylid_restrict",
        "tinylid_set_parallel_for", "tinylid_set_threads", "tinylid_set_vad",
        "tinylid_speech"
    ];
    const require = (ok, msg) => { if (!ok) throw new Error(msg); };
    const module = new WebAssembly.Module(bytes);
    const imports = WebAssembly.Module.imports(module);
    require(imports.length === 1 && imports[0].module === "env" &&
        imports[0].name === "now" && imports[0].kind === "function", "wrong import contract");
    const exports = WebAssembly.Module.exports(module);
    const expected = ["memory:memory", ...functions.map(name => name + ":function")].sort();
    require(JSON.stringify(exports.map(x => x.name + ":" + x.kind).sort()) === JSON.stringify(expected), "wrong export contract");
    const {exports: api} = new WebAssembly.Instance(module, {env: {now: () => performance.now()/1000}});
    require(api.tinyasr_version() === 10, "wrong C ABI version");
    require(api.memory instanceof WebAssembly.Memory &&
        (typeof SharedArrayBuffer === "undefined" || !(api.memory.buffer instanceof SharedArrayBuffer)), "unexpected shared memory");
    const ptr = api.tinyasr_alloc(16) >>> 0;
    require(ptr > 0 && ptr % 16 === 0 && ptr + 16 <= api.memory.buffer.byteLength, "invalid allocation");
    const owned = new Uint8Array(api.memory.buffer, ptr, 16);
    owned[0] = 42;
    require(owned[0] === 42, "unusable linear memory");
    api.tinyasr_dealloc(ptr, 16);
    return {abi: 10, imports: imports.map(x => x.module + "." + x.name),
        exports: expected, memory: "unshared", allocation: "pass"};
};
