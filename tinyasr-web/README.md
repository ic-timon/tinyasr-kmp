# Web worker transport (G5-02 private development)

Internal JS module for the later Kotlin/JS/Wasm facade, **not** the default
SDK or public model provider. Owner-approved non-release development input:
exact pinned upstream prebuilt SIMD128 Wasm, SHA256
`feaf674f85b66ff80243397f3c10f103d5eef92ffae277490601ea45af2eb0e7`.
Fresh source builds still differ byte-for-byte (#30). No trust/attestation
or release change, no automatic asset download, no models embedded.

For a private explicit sidecar, copy these two modules
(`client.mjs`, `worker.mjs`) and the already reviewed
[`abi.js`](../spikes/g5-01-wasm/abi.js) to one local directory, serve as
JavaScript modules. The host supplies the verified Wasm and decoded
model buffers, no implicit path/URL scanning. The actual browser
[smoke](../spikes/g5-02-worker/) performs this assembly.
The Worker runs the exact existing ABI10 contract probe before owning
its own inference instance.

```js
const transport = new WorkerClient(workerUrl, {timeoutMs: 120_000});
await transport.init({bytes: wasmBuffer, sha256: pinnedWasmSha});
const model = await transport.openModel(
  {bytes: asrBuffer, sha256: pinnedDecodedAsrSha},
  {bytes: vadBuffer, sha256: pinnedDecodedVadSha});
const task = await transport.create(model.handle, "live", "en");
const update = await transport.push(task.handle, pcmBlock);
const final = await transport.finish(task.handle);
await transport.release(task.handle);
await transport.release(model.handle);
await transport.close();
```

The caller supplies canonical contiguous 16k mono f32 samples; the
transport does not define the public audio/task semantics. Existing
Kotlin event parser/reducer, canonical PCM ingestion, ModelSet/LID,
paragraph/context, Auto, browser cache and Kotlin consumer API are
later work (#35/#40). No microphone/permissions.

## Protocol and bounds

- An explicit owner per Worker. Positive monotonically increasing
  request IDs, one in-flight request; no unbounded queue. Success
  envelope has same ID and typed payload (`handle`, `packet`,
  `released`, `drained`, etc.). Worker-owned increasing opaque handle
  IDs map to typed model/file/session; raw native pointers never
  leave the Worker. Exact ASCII language code from actual model list,
  beam 0..64, size/finite sample checks before native operation.
- `init` and `openModel` transfer caller-owned buffers, verify exact
  SHA256 in Worker; each model buffer and combined ASR+VAD inputs
  bounded to 64MiB; at most two models/ten total handles. These are
  input/admission bounds, not a Wasm allocator peak-memory guarantee.
  Canonical PCM chunks 1..65536 samples. `push` copies by default;
  explicit `{transfer:true}` requires a whole owned Float32Array,
  transfers it and invalidates the caller buffer. Native alloc/copy
  and dealloc are entirely Worker-owned; returned JSON strings copied
  immediately before any next native call, bounded 4MiB UTF-8.
- LIVE push/finish return native JSON event packets. FILE push does
  not return text; every FILE push must be followed by next until null
  before another push or finish is admitted (prevents unbounded upstream
  pending audio without imposing a valid-duration cap). Finish exactly
  once, then next until null+drained; packets are copied verbatim,
  retaining native commit/partial/replace/EOU and join/time semantics
  for the later common parser, not new ASR semantics. Stale/wrong-kind
  handles, invalid states, repeat finish/release, child-before-parent
  ownership and invalid inputs are typed ordinary errors, leave
  healthy Worker reusable.
- Cancel between commands releases the one task. Explicit close
  frees all children then owners and acknowledges completion; repeat
  close succeeds locally. Synchronous native calls cannot reliably
  be preempted by another Worker message; hard terminate or close
  while pending terminates that Worker realm, rejects pending
  promise, no claim of cooperative native destructor completion.
  Browser Worker has no reliable exit event for silent termination:
  configurable conservative request timeout (default120s,
  1..600000ms) marks terminated state and rejects pending operation;
  this is an event-loop-observed timeout, not a real-time
  latency guarantee. No automatic retry/resume.
- Ordinary `protocol`/`model` errors reply with same request ID.
  Fatal `WebAssembly.RuntimeError` reports `trap` and abandons the
  entire realm without further native operations/destructors.
  Unexpected execution, Worker load/message failure and invalid
  transport envelopes are terminal instead of recoverable errors.
  Client tears down and rejects its single pending request; no
  post-failure success. Actual startup failure and silent termination
  are verified; no deliberately induced TinyASR native trap claimed.

This is a private trusted local sidecar; full Web SDK artifact metadata,
verified model acquisition/permissions, platform lifecycle and
release/reproducibility remain separate.
