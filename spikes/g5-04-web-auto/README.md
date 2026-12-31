# Kotlin/Wasm automatic model-set development slice

Historical Auto evidence. Current context and explicit optional TinyPar
support: [Web context/TinyPar](../g5-04-web-context/README.md).

Related #40, #25 and #41. Explicit browser host configuration, the common
model graph, and the same task API as JVM/Native:

```kotlin
val config = BrowserModelSetConfig(
    moduleUrl = "/sdk/kotlin-bridge.mjs",
    workerUrl = "/sdk/worker.mjs",
    wasm = verifiedWasmBlob,
    models = ModelSet.auto(latinPack, mandarinPack),
    source = BrowserByteSource { asset -> hostLoad(asset) },
    cacheNamespace = "my-models",
)
withTinyAsr(config) { asr ->
    asr.recognize(pcm).collect { update -> /* render snapshot */ }
}
```

Both pack descriptors depend on the same explicit VAD and LID pack.
The existing ModelSet graph checks role/ABI/language ownership and
compatibility. Catalog configuration requires a reusable immutable Blob
for Wasm; the explicit browser source supplies Blob/File or one owned
ArrayBuffer per miss. Other ModelSource bindings and paragraph roles
are rejected (not silently ignored). No automatic model download or
resource scanning; standard browser pack resource artifacts are a
separate next slice.

The catalog probes the actual detector model and capabilities at open.
It does not load any ASR until a task selects one. Detector uses the
pinned native TinyLID with Silero VAD in its own scoped Worker; it is
released before the selected ASR Worker opens. The actual ASR language
set is verified on each selected pack open. Common candidate order,
confidence, explicit fallback, no-speech and bounded original-PCM
prefix replay apply. Shared decoded SHA cache reuse holds across
scoped Workers in the chosen namespace; a hit proves decoded content,
not newly fetched encoded provenance. No cross-task/process fetch
deduplication or global memory bound is claimed.

The exact locked non-release prebuilt has the actual TinyLID ABI10
load/set_vad/detect/language/count/free exports. Context and TinyPar
exports exist but are not wired here. Context/paragraph remain typed
Unsupported; no fake formatting. JS-IR, Safari/mobile, real devices,
formal fresh Wasm attestation and release remain unverified.

## Reproduce and evidence

Build an isolated private Wasm-only SDK publication and ordinary
sole-coordinate consumer exactly as in
[the typed Web smoke](../g5-04-kotlin-web/README.md), using this directory's
[Main.kt](Main.kt) instead of the single-pack consumer. Add
`--catalog` to the same private browser runner command; it serves only
the additional existing pinned Mandarin PCM, Mandarin and LID gzip
files. The previous single-pack smoke remains unchanged without
`--catalog`. No new dependency/model downloads, raw assets in Git or
remote publication. All actual builds deny external network; browser
uses explicit isolated headless shell1248, private profile/cache and
localhost-only network, same-origin CSP.

Actual macOS ARM64 Kotlin Toolchain 0.15/Kotlin 2.5.0 isolated local
KLIB publication and both independent consumer compile/link passed:

| Artifact | Bytes | SHA256 |
|---|---:|---|
| Kotlin/Wasm KLIB | 372348 | `f5e0186b834fda6ee04acdf998352addecfcac7672e2575dbc93ff446194fc4e` |
| Catalog app.wasm | 3148080 | `9c8d602db8bb82c825b64342b8adf995c8d48b612bc583776014c156ea05d147` |
| Prior single-pack regression app.wasm | 3091900 | `a17544ac9d90c6e9cfb2164526b2679d654b24c68f5be26f3aff086ae4612830` |

All resolved ASR/VAD manifests now validate before any detector I/O.
Malformed language in a later pack rejects with InvalidInput, zero
source calls and zero Worker constructor admissions (test-only trap).
LID client and Worker reject shared-buffer PCM, keeping the same owned
ArrayBuffer boundary as recognition push; inert Node client probe
confirmed rejection without an admitted Worker request.

Actual Chromium catalog smoke: detector only (two source calls for
VAD/LID) at startup. Existing English FILE Auto timed units exactly
matched explicit English (17 units), original single-use Flow collected
once. Existing Mandarin LIVE Auto selected zh-Hans and exactly matched
the explicit final units. Actual output:
“Although free people were inside the house when the car impacted it,
none of them were hurt.” and “他称他制作了一个 WiFi 门铃。”
Exactly four explicit source calls in total, one per pinned decoded
VAD/LID/Latin/Mandarin asset. Supported detector, high-confidence
constraint, unsupported candidate before source consumption, explicit
fallback matching exact units, and EOF silence exercised. The
single-pack actual browser regression at the preceding code revision also passed FILE17/LIVE17,
two source calls, cancellation before subsequent admission, reuse and
unsupported behavior. Fixtures attribution:
[NOTICE](../../tests/fixtures/NOTICE.md).
Existing safe `ci/validate.py common-test` before the narrow browser-only corrections passed 79/79 actual common
JVM tests (no additional native runtime claim). No ASR-quality benchmark.

#40/#25/#41 and fresh-built #30 remain open.
