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
transport does not define the public audio/task semantics. Follow-on
development now wires the common Kotlin/Wasm task API, browser cache,
ModelSet/LID/Auto, task-local context and explicit TinyPar.
See [actual typed context and paragraph proof](../spikes/g5-04-web-context/README.md).
No microphone/permissions or release claim.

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

## Optional browser model content cache (G5-03)

Internal model-source adapter for later typed Kotlin model packs:
`model-store.mjs` alongside the explicit sidecar above.

```js
const store = new BrowserModelStore({namespace: "my-app-models", persistence: "prefer"});
const asr = await store.load(asrDescriptor, async () => hostSuppliedBlob);
const vad = await store.load(vadDescriptor, async () => hostSuppliedVadBlob);
const model = await transport.openModel(asr, vad); // transfers owned buffers
// New Worker later: await store.load(asrDescriptor), no source if cached.
await store.clear(); // explicit own-namespace contents only
store.close();
```

Descriptor has safe flat name, decoded sizeBytes/SHA256 and optional
gzip encoded sizeBytes/SHA256. Source is an explicit host callback
returning immutable Blob/File or an owned ArrayBuffer (detached at
admission). `BrowserModelSource.fromBlob` and `fromOwnedBytes` are
convenience adapters. No URL interpretation/fetch. Source must
itself bound any external acquisition before handing data to the SDK.
The store checks supplied size before allocating, hashes encoded gzip
and bounded decoded output, verifies decoded size/SHA; gzip uses
browser DecompressionStream and secure-context SHA-256. Fixed encoded
pin means no assumption about arbitrary untrusted unpinned gzip.
Encoded and decoded each <=64MiB; actual browser engine/allocator
overhead not a zero-copy promise.

Persistent optional IndexedDB stores immutable verified decoded Blob
under decoded SHA, independently of source/pack name. A hot hit checks
size and SHA again and supplies one fresh owned buffer to Worker
transfer, no perpetual secondary in-JS model copy. A decoded cache hit
does not assert that the specified gzip source was fetched again.
Cold decoded Blob avoids an extra Blob snapshot; cold gzip or owned
buffer may make one snapshot for persistent cache. Worker independently
verifies transfer and uses fresh linear-memory views after allocations.
Per-store one operation, no unbounded request queue; cap default256MiB,
up to512MiB and 128 cached records per namespace (only metadata/Blob
references inspected for capacity, not whole model bytes). Cap reached
returns verified uncached data, never silently evicts unrelated entries.
Persistence `prefer` falls back explicitly to memoryless operation if
browser storage unavailable, `required` requires storage capability
(no automatic fallback), `none` disables storage. Even required
capability does not override a configured content capacity; check the
result's `cache: hit|stored|uncached` and `capability`. Each uncached
load requires its own explicit source; no hidden in-memory cache.

A corrupt cache hit evicts only its own SHA entry (does not delete
newly replaced token from another store) and rejects this load **even
if** source offered. Subsequent explicit source call can repair.
`clear` deletes only the selected own namespace's blob store, not
origin storage or other namespaces. Independent tabs may subsequently
perform other explicit writes; no cross-tab deduplicated scheduling or
hostile origin threat model. Close releases this DB handle, no cached
model byte arrays retained by the store. Worker release does not
promise Wasm linear memory shrink; internal stats report current
pages/handle counts without native handles.
