# Optional model packs for Kotlin/Wasm (private local development)

Related #25/#41/#40. These separate descriptor artifacts and static
assets use the exact upstream.lock model pins, never put weights in
the SDK KLIB, source checkout or public repository. Common contains
VAD/LID only; TinyPar is not yet supported on Web and is **not included**.
The Latin, Mandarin and Cantonese descriptors each depend on the same
common descriptor; only selected static resource packs need deploying.

A consumer declares only the language coordinates (private local
`org.tinyasr.localweb:tinyasr-model-latin:0.0.1-development`,
`tinyasr-model-mandarin:0.0.1-development` in this example).
Core and common are exported transitively. No handwritten filenames
or hashes in application code:

```kotlin
import tinyasr.*
import tinyasr.packs.*

val config = BrowserModelSetConfig(
    moduleUrl = "/sdk/kotlin-bridge.mjs",
    workerUrl = "/sdk/worker.mjs",
    wasm = verifiedWasmBlob,
    models = ModelSet.auto(LatinPack, MandarinPack),
    source = browserModelPackSource("/assets/"),
    cacheNamespace = "my-app-models",
)
withTinyAsr(config) { asr ->
    asr.recognize(pcm).collect { update -> /* render update */ }
}
```

The explicit opt-in helper fetches only the exact pinned resource
paths under the supplied same-origin directory, no redirect or
cross-origin fallback. Paths use an opaque `.gz.pack` suffix so a
static server need not infer content encoding. Serve those exact
compressed bytes (not HTTP-decoded gzip). The helper requires a
directory URL ending in slash, checks known exact assets, bounds
Content-Length and actual streamed length, aborts its request on
caller cancellation, and passes an immutable Blob to the SDK.
BrowserModelStore still verifies encoded and decoded SHA for cold
reads; hot cache hits verify decoded content, not fresh encoded
provenance. No library-initiated network is required if the host
supplies its own BrowserByteSource/Blob instead. No microphone,
permission handling or implicit remote source.

## Local private staging

Using the already available pinned upstream compressed files and
verified SDK private Kotlin/Wasm publication from
[Web Auto](../../spikes/g5-04-web-auto/README.md):

```sh
python3 model-packs/web/packs.py prepare --output "$PRIVATE_SCRATCH/producer"
python3 model-packs/web/packs.py stage --models "$VERIFIED_MODEL_DIRECTORY" \
  --output "$PRIVATE_SCRATCH/resources" --packs latin mandarin
```

The destination must be new, under /tmp and outside any Git checkout
or worktree (including symlink alias). Guard runs before pin reads and
writes. Staging verifies original compressed and decoded size/SHA and
license files, copies exact raw gzip to static per-pack directories
with license/NOTICE sidecars, and emits a resource receipt. Include
`cantonese` in `--packs` only if desired; common is included once.
Private staging is not a license/release or publishing decision.

In the generated producer use the exact installed isolated Kotlin
Toolchain 0.15.0/Kotlin 2.5.0, explicitly isolated bootstrap/shared
cache/JDK state/home and private `-Dmaven.repo.local=<scratch repo>`
as documented in
[typed Web smoke](../../spikes/g5-04-kotlin-web/README.md).
Publish to that local repo only:
`./kotlin --shared-cache-dir=<isolated cache> publish --build-dir=<scratch build> mavenLocal`.
The four modules contain descriptor code but no model data. Create a
separate application using [Usage.kt](Usage.kt) in its app/src and
[consumer.module.yaml](consumer.module.yaml) as app/module.yaml;
build `-m app -p wasmJs` into a new private directory. Only the two
pack coordinates are declared; no source/friend access.

Run the existing isolated browser command in the
[Web Auto README](../../spikes/g5-04-web-auto/README.md), adding
`--pack-resources "$PRIVATE_SCRATCH/resources"` alongside `--catalog`.
The runner serves only the exact selected pinned static model paths,
rejects surplus pack files, checks the compiled app in scratch, and
uses private pinned headless shell 1248, localhost-only networking,
same-origin CSP and no default browser caches.

## Actual evidence

Actual isolated macOS ARM64 offline Amper publication of all four
descriptor-only KLIB leaves and ordinary separate two-coordinate
consumer build/link passed. Local publication metadata exports the
core and common coordinates on each language API variant; common is
a single dependency. KLIB ZIP inspection found no model payload.

| KLIB | Bytes | SHA256 |
|---|---:|---|
| common | 10431 | `d1370d2330eb296e6b53529f5a3c9d80092c408d9fba432ac0841f5cc28959ac` |
| latin | 4386 | `51843235c2054ea3655f41f0730c39190f0a7c6d24303b1bcda7e5aa9f56ef7a` |
| mandarin | 4389 | `c8b46ecde80fbdda8b8e204430424026d31d7532be9da6828f6fe9c54b1a7676` |
| cantonese | 4313 | `af2a3b854362d3c798f8cba727a6c74f54adf65b3bb2cea2feb350854d2cd3a4` |

The full private resource stage had 5 pinned assets / 114,993,253 bytes,
one VAD/LID common. The selected stage had four assets / 75,265,126
bytes, no Cantonese or TinyPar; no copied model bytes by ABI. The
actual linked app.wasm was 3151403 bytes SHA256
`862f1456b4c30f0bbc29ea7d92ec478fc649fbba23707e742d29e78aa4f93a9f`.

Actual isolated Chromium loaded the ordinary consumer and pinned
non-release ABI10 Wasm: English FILE Auto/exact 17 timed units
identical and Mandarin LIVE Auto/exact final units identical, four
source calls AND four exact selected static path requests (one each
VAD, LID, Latin, Mandarin), no Cantonese. Candidate/fallback, silence
and once-only PCM claim regression also passed. Three model-free
staging guard/descriptor tests passed. No new data/tool downloads,
actual Cantonese inference, Safari/mobile/JS-IR/device runtime, fresh
Wasm attestation, public distribution or release. #25/#41/#40 stay open.
