# G5-03 actual browser cache / bounded transport observation (Related #35)

Non-release local development approved while #30/#33 formal gates
remain open. Mac ARM64 macOS27.2.1 (26B131), Node26.10.0,
Python3.14.7, pinned existing private browser headless-shell
revision1248 tree SHA256
`80fa217403ab5b7142461758ad9d7ecfd5cca3ac0bbe5aba1f02a1bf2ebe6220`.
Same explicit approved upstream prebuilt Wasm and finite public English
PCM from [G5-02 evidence](G5-02-worker.md) plus the exact **existing**
HF compressed Latin and VAD inputs:

| Asset | compressed size / SHA256 | decoded size / SHA256 |
|---|---|---|
| en/es/it/pt | 32201841 / `7f2dcfcf16abd076769291aff538afa48ae08697c1ec69b90c7b9896f28b2e20` | 36923569 / `93d31b5893148bc52012611ad0075fd84d1b51eee5b32bac8fca39fa1c8afdf3` |
| VAD | 1936861 / `4f4fd094f7d05a852d037c5c190c91fd2c0b87047f4f788da63ad7322e7fbc13` | 2204103 / `f6f4407b41e05e277e7f5cfd9b9ae957b1dfe763c6076a934734c0b448e09b31` |

Actual [browser smoke](../../spikes/g5-03-model-store/README.md),
isolated fresh browser origin/profile, external network denied
(local allowlist server only), actual IndexedDB storage. Exact
compressed/decompressed hashes both checked and negative tiny encoded
and decoded pins rejected. Cold explicit two source calls, new
BrowserModelStore + new Worker hot load with no source call. Both
actual FILE 120,640 frames / 76 finite chunks, 17 final timed units,
exact same-mode units between cold/hot; actual same text as G5-02
fixture (not a benchmark). Both transferred owned model buffers to
Worker and each owned PCM block detached. Actual Wasm linear memory
observations both runs: initial1,179,648, after model load92,209,152,
after 76 FILE chunks/drain92,209,152 and after release92,209,152 bytes;
model/task handles both zero after release. This exercises real memory
growth and safe fresh views, no promise of shrinking pages or
indefinite bounded LIVE history, long-duration runtime stability,
or memory/latency guarantee. Existing one-pending request/FILE drain
admission prevents unbounded transport input queue.

Actual cache cases all passed: VAD same decoded SHA hit from another
descriptor name, same-size corrupted VAD data rejects and evicts
without touching offered source, explicit next miss then explicit
source repair (total 3 actual source calls across all model loads),
ASR still hot; own clear causes both model misses while another
namespace's sentinel remains; preference unavailable fallback with
explicit owned buffer transfer and uncached state, required unavailable
error before callback; small configured capacity returns uncached,
oversized pin rejected before source, tiny wrong encoded and decoded
gzip digests rejected. No hidden fetch or global browser storage clear.
Actual original #33 finite browser Worker regression passed after
adding internal memory stats (LIVE20 events/17 units FILE17 units,
ordinary/cancel/close/timeout/handle cap/file drain tests unchanged).

No browser default cache/installation, microphone or device, model
download, extra corpus, public distribution, fresh release Wasm
attestation or full Kotlin facade. #35 remains partial while formal
dependencies and platform validation remain open.
