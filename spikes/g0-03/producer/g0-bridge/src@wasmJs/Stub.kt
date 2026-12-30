package spike

// The worker transport itself is independently checked; no fake synchronous return.
actual fun stubValue(): Int = error("G0 spike uses the separate worker resource, not a synchronous Wasm API")
