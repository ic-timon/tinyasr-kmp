# Optional model packs for Kotlin/Wasm (private local development)

Related #25/#41/#40. These separate descriptor artifacts and static
assets use the exact upstream.lock model pins, never put weights in
the SDK KLIB, source checkout or public repository. Default common contains
VAD/LID only; TinyPar is available as a separate explicitly selected
`ParagraphPack` descriptor and resource.
The Latin, Mandarin and Cantonese descriptors each depend on the same
common descriptor; only selected static resource packs need deploying.

A consumer declares only the language coordinates (private local
`org.tinyasr.localweb:tinyasr-model-latin:0.0.1-development`,
`tinyasr-model-mandarin:0.0.1-development` in this example).
Core and common are exported transitively. No handwritten filenames
or hashes in application code:

```kotlin
import io.github.ictimon.tinyasr.*
import io.github.ictimon.tinyasr.packs.*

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
with license/NOTICE sidecars including byte-exact third-party
`NOTICE-MODELS.md`, and emits a resource receipt. Include
`cantonese` in `--packs` only if desired; common is included once.
Private staging is not a license/release or publishing decision.

In the generated producer use the exact installed isolated Kotlin
Toolchain 0.15.0/Kotlin 2.5.0, explicitly isolated bootstrap/shared
cache/JDK state/home and private `-Dmaven.repo.local=<scratch repo>`
as documented in
[typed Web smoke](../../spikes/g5-04-kotlin-web/README.md).
Publish to that local repo only:
`./kotlin --shared-cache-dir=<isolated cache> publish --build-dir=<scratch build> mavenLocal`.
The five modules contain descriptor code but no model data. Create a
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

## Initial four-pack evidence (before optional paragraph)

Actual isolated macOS ARM64 offline Amper publication of all four
descriptor-only KLIB leaves and ordinary separate two-coordinate
consumer build/link passed. Local publication metadata exports the
core and common coordinates on each language API variant; common is
a single dependency. KLIB ZIP inspection found no model payload.

| KLIB | Bytes | SHA256 |
|---|---:|---|
| common | 10958 | `1e729fd967d67cab35932912a9b265a3092c87e3944310acebf217dca62933bc` |
| latin | 4387 | `12f2194fe98b3b952ab0337bba43e02ce84a676f823ce373e0bfc3e56d14f497` |
| mandarin | 4392 | `0a5ae1ba9b1a595a4dfc29f51293562e3ea56eac16871325ad0883a0623493ce` |
| cantonese | 4313 | `abe118762466699473fc30c787a92d27f1a55478949570f823e27a0102f803c3` |

The full private resource stage had 5 pinned assets / 114,993,253 bytes,
one VAD/LID common. The selected stage had four assets / 75,265,126
bytes, no Cantonese or TinyPar; no copied model bytes by ABI. The
actual linked app.wasm was 3154068 bytes SHA256
`a601c10290eb947d4b194b3bee49d9775725b1e6c4deefdbfabfabf23aa422c1`.

Actual isolated Chromium loaded the ordinary consumer and pinned
non-release ABI10 Wasm: English FILE Auto/exact 17 timed units
identical and Mandarin LIVE Auto/exact final units identical, four
source calls AND four exact selected static path requests (one each
VAD, LID, Latin, Mandarin), no Cantonese. Already-cancelled direct public source caller initiated
zero extra requests (the exact four-URL assertion includes the attempted
cancelled call). Candidate/fallback, silence
and once-only PCM claim regression also passed. Three model-free
staging guard/descriptor tests passed. Both selected/full resource trees
restaged with exact model receipts unchanged and each included
`NOTICE-MODELS.md` byte-identical to docs/third-party/NOTICE.md
(SHA256 `b357e1fd28e172f5be7b958b8114490731c4f062682e1f3182ccc9bc14436c6b`). No new data/tool downloads,
actual Cantonese inference, Safari/mobile/JS-IR/device runtime, fresh
Wasm attestation, public distribution or release. #25/#41/#40 stay open.

## Explicit optional TinyPar

The default two-language invocation above remains unchanged. Add just
the local `tinyasr-model-paragraph:0.0.1-development` coordinate and
compose with the additive shared dependency overload:

```kotlin
val configured = config.copy(
    models = ModelSet.auto(LatinPack, MandarinPack, shared = listOf(ParagraphPack))
)
withTinyAsr(configured) { asr ->
    asr.recognize(pcm).collect { update -> /* render */ }
}
```

Shared roots must be language-free; the existing graph resolver checks
role, revision identity, ABI, graph/cycle and source compatibility for
every owner. The original vararg overload and original root pack
markers are unchanged; the resolved graph/bindings include the
additional shared pack. Default and explicit selections coexist in
ModelStore, with verified content shared. No implicit model load or
change to language ownership.

Stage exactly one additional asset by adding `--paragraph` to the
private stage command and use [ParagraphUsage.kt](ParagraphUsage.kt)
and [paragraph-consumer.module.yaml](paragraph-consumer.module.yaml)
for the source-free consumer. The static resource directory is
`tinyasr-models/paragraph/`; the exact pinned original TinyPar gzip
(714826 bytes, SHA256
`cc84c450dd4e4fd84932e09f1e4154cced22ce2026a2e949d26ceeca072a4d50`)
and verified model NOTICE/license sidecars are included only when
requested. With the runner, add `--paragraph` alongside `--catalog`
and the explicit selected `--pack-resources`. The regular default
runner still refuses a surplus paragraph resource.

Actual renewed local offline Amper publication of SDK and five
descriptor-only artifacts; ordinary default two-coordinate and opt-in
three-coordinate independent browser apps compile/link. Exact receipts:

| Artifact | Bytes | SHA256 |
|---|---:|---|
| common KLIB | 11182 | `6d3a2da39554afba536b33a0ab4e5b6608c1a44f581e32435dee301c7744aa74` |
| latin KLIB | 4383 | `4e7d611f9d892a3ba9f53ffa1c0528e7859406e1103b94a89eefd03a5f60ae5f` |
| mandarin KLIB | 4389 | `bf93057225dd7e0fccdf6ddfb6da1a982104ad5542d72c26bf64693f310d96d1` |
| cantonese KLIB | 4317 | `b3e28c5c1f0854d7dfe0f1d84ad040475464dff24054c6f26294f56483fb9f9d` |
| paragraph KLIB | 4336 | `f8441ad6e29e6133ca426d782a97bac062c165e0a2757421c762639532e39b42` |
| default app.wasm | 3156601 | `f770590fc239e8a23262b0a106df4fab079632f654897071c2159f29c6dc4356` |
| opt-in app.wasm | 3144976 | `a746c8ce35762b8368192e8434a90b8629548050945dad1f344aa20b23e14207` |

No model payload in KLIB ZIPs. Default static selected receipt has
4 assets / 75,265,126 bytes; opt-in selected has the exact same four
plus only TinyPar (5 / 75,979,952 bytes, no Cantonese). Paragraph
NOTICE-MODELS.md byte-identical to original third-party notice.
Actual isolated Chromium default consumer passed exact English FILE17
and Mandarin LIVE final units, 4 exact static requests, no paragraph
request. Separate opt-in consumer first ran default English FILE17,
then opened composed ModelSet with ParagraphPack; no extra request at
detector startup nor Auto silence; selected English FILE then loaded
the single optional paragraph resource, actual same-mode raw timed
words matched default. Exact four requests in this finite opt-in
English-only run: VAD, LID, Latin, paragraph. No claim of visible
newline change or new model quality. Existing actual common JVM suite
80/80 (new shared graph/store/identity/role/source test) and three
model-free packaging checks passed. No additional assets downloaded,
no raw data Git/public distribution, hardware or fresh Wasm attestation.
