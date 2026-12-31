# Typed Kotlin/Wasm browser SDK development slice (Related #40)

Historical first-slice evidence. Current context support is covered by
[Web context/TinyPar](../g5-04-web-context/README.md); the smoke now uses
invalid context (rather than valid-but-unsupported) for the preclaim check.

This is Kotlin **wasmJs**, not JS-IR. The ordinary Kotlin consumer in
[Main.kt](Main.kt) uses the same public PCM, task, result, Flow and
lifecycle types as the native/JVM SDK, without friend access.

```kotlin
val config = BrowserTinyAsrConfig(
    moduleUrl = "/kotlin-bridge.mjs",
    workerUrl = "/worker.mjs",
    wasm = verifiedWasmBlob,
    pack = explicitAsrVadPack,
    source = BrowserByteSource { asset -> hostLoad(asset) },
    cacheNamespace = "my-app-models",
)
withTinyAsr(config) { asr ->
    val text = asr.transcribe(PcmSource.fromSamples(samples), Language.English)
    asr.recognize(PcmSource.fromSamples(samples), Language.English)
        .collect { update -> /* render revisable snapshot */ }
}
```

The host explicitly supplies same-origin SDK module/Worker URLs and
verified Wasm bytes. The byte source supplies Blob/File or an owned
ArrayBuffer (transfer consumes it); no implicit download, mic, global
cache or default host URL. The browser store checks pinned encoded and
decoded identities, with explicit cache policy and namespace.
A corrupt cache is not silently repaired. The Worker exclusively owns
the native objects; request timeout is configurable, not a guaranteed
inference latency. This slice takes a single explicit ASR+VAD pack. Auto,
detectLanguage, context, TinyPar and multi-pack dependency composition
are not implemented on Web and are not silently substituted. Unsupported
Auto/context reject before claiming the PCM source. Browser Wasm SIMD
is checked; the Kotlin/Wasm application itself also requires
browser support for its compiler's Wasm features.

## Reproduce locally

Use the project's existing pinned Kotlin Toolchain 0.15/Kotlin 2.5.0
and already installed JDK/isolated dependency cache; do not provision
new tools or access a default browser cache. In a fresh private scratch:

1. Copy the real `tinyasr-kmp/src` and platform source directories,
   the existing `kotlin` wrapper, and
   [producer.module.yaml](producer.module.yaml) as the copied module YAML.
   Set `project.yaml` to `modules: [tinyasr-kmp]`. This is a Wasm-only
   publication projection of the production sources, not a second SDK.
   With a private `user.home` and `-Dmaven.repo.local=<scratch repo>`
   in `KOTLIN_CLI_JAVA_OPTIONS`, publish using
   `./kotlin --shared-cache-dir=<isolated cache> publish mavenLocal`.
   Use existing exact JDK25 provisioning state in the private build
   directory if necessary; absent local dependencies fail offline.
2. In a separate consumer scratch project, copy [Main.kt](Main.kt) into
   `app/src`, [consumer.module.yaml](consumer.module.yaml) to
   `app/module.yaml`, and set `project.yaml` to `modules: [app]`.
   Its only dependency is the staged SDK coordinate. With the same
   private Maven repository and isolated cache, build
   `./kotlin --shared-cache-dir=<isolated cache> build -m app -p wasmJs`.
3. Run the real browser smoke with the compiled app directory inside the
   private scratch (see [Worker smoke](../g5-02-worker/README.md)):

```sh
python3 spikes/g5-02-worker/check.py --wasm "$VERIFIED_UPSTREAM_WASM" \
  --fixtures "$EXISTING_PUBLIC_FIXTURES" --cache-models "$VERIFIED_HF_MODEL_DIRECTORY" \
  --typed-app "$TYPED_APP_BUILD" \
  --browser-root "$EXISTING_VERIFIED_PRIVATE_HEADLESS_SHELL" \
  --work "$NEW_PRIVATE_SCRATCH"
```

Only localhost access, private profile/cache/temp/home, same-origin
CSP, explicit browser isolation with SKIP_BROWSER_GC=1. No public
publication, model distribution or new download. The exact existing
Wasm prebuilt is a non-release development input approved while #30
strict fresh-build reproducibility remains blocked.

## Actual local evidence

On macOS ARM64, the final offline isolated producer publication and
separate sole-coordinate consumer compile/link passed. The staged
KLIB was 352416 bytes, SHA256
`4c170b58a6991940e7acf56723906bab943e0910f082d7000d4785aa33c610f3`;
linked app.wasm was 3089755 bytes, SHA256
`fe749d61777fd0128b26fedba3952f6c387cb3818288ddf5b057223248e8e513`.
The isolated Chromium headless shell 1248 actually instantiated the
Kotlin application and ran the pinned upstream ABI10 Wasm
(SHA256 `feaf674f85b66ff80243397f3c10f103d5eef92ffae277490601ea45af2eb0e7`)
in a Worker.

The existing locked 120640-frame English fixture
([attribution](../../tests/fixtures/NOTICE.md)) produced 17 FILE units,
17 final LIVE units and identical final text. Explicit model source
was called twice (ASR and VAD). The ordinary public consumer checked
typed rejection before input claim, single-use replay rejection,
monotonic LIVE revisions, cancellation without successful terminal,
silence reuse and typed Closed after scope release. SIMD unavailability
was **simulated** by temporarily overriding the feature probe in the
actual browser; Chromium itself supports SIMD. The locked fixture and
asset identities are checked by the runner and consumer, not replaced
with mock ASR output.

A test-only same-origin host deliberately suspends the first cache probe.
Cancellation before its simulated miss settles yields cancellation, exactly
init/asset/close, zero host source calls and no further native admission.
Each already-admitted shielded opening operation can settle for cleanup;
caller cancellation is checked before and after each admission, including
failed cache lookup.

No Safari/mobile, JS-IR, real unsupported-SIMD device, microphone,
normal multi-platform publication or fresh attested Wasm build tested.
No new Native/JVM runtime claim; those use the unchanged default
context-support path. #40 remains open.
