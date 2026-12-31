# G3-03 standalone public TinyLID

Implementation `648df546d204a85c89b0d208de37c7e8527fb561`. Actual Mac
ARM64 27.2.1 (26B131), Xcode 27.2 (27B52), Rust 1.98.0,
Kotlin Toolchain 0.15.0/Kotlin 2.5.0, Temurin 21.0.12+8 and prior
verified provisioned Native compiler 25.0.5.1+2. Isolated existing pinned
caches, network denied, no assets/new acquisition.

Optional `lid` role with required existing Silero VAD in raw local
configuration or verified ModelStore; existing explicit ASR pack unchanged.
Read bounded TLID v1 class-table prefix only from the exact owned bytes
passed to the existing C loader (not model weights reimplementation).
Actual pinned decoded LID size 4,443,098 bytes SHA256
`fd4535843d26625a3267b5ca269e145007c62188da718672930bb409653e64bc`,
79 classes including other; native class name normalization ckb/kmr
to ku-Sorani/ku-Kurmanji and allows() base/variant rules preserved.
Both actual installed LID copies rehashed exactly. Native validates full
model and VAD through existing bridge. Same VAD and English ASR hashes
as [G3-01](G3-01-model-store.md). No JNI export or ABI change.
Default sorted local ASR codes, explicit ordered candidate list may
include other supported LID classes in standalone detection. Unsupported
candidate list fails typed NO_SUPPORTED_CANDIDATE before claiming source,
no silent filtering or fallback.

Provisional bound 479,744 real frames, largest 512-frame VAD block
multiple below native 480,000 cap. Exact horizon stops source collection
without polling another chunk for EOF; native rc0 then PREFIX_INCONCLUSIVE.
Normal EOF padded only in private detector copy by up to 511 zero frames
to cover native floor(PCM/512) VAD input; examinedFrames original, no
source mutation/replay. NoSpeech means complete EOF and no VAD-accepted
speech (native filters short sounds); no universal acoustic assertion.
Threshold 0.5 configurable and not retuned, candidate-conditional
probabilities. Managed owner lease spans input and admitted detector call;
cancel/close waits for safe synchronous call settlement, no success after
cancel, unrelated siblings unaffected. Auto/fallback not implemented.

## Actual public entry points

Network-denied `native-build/build.py prepare --source <pinned>` and
`./kotlin --shared-cache-dir=<isolated> build -m tinyasr-kmp -p jvm`,
`-p macosArm64` actual main/test compile and Native test link. Existing
JDK25 provision-state reused as in G2-07. Verified actual JVM JAR 1,305,248
bytes SHA256
`3fa00837cf60a688348059ff4cdfb01a01a833e12193ac63baae0a04cf8bc2fa`;
Native main KLIB 312,486 bytes SHA256
`06b7ac11bdbf971dcf19d211aa35c698c517de76fa47f9c3ae68df9114528330`,
cinterop 7,429,182 bytes SHA256
`97a226f75e8641557ec6d4520b67f6e12a3c57d0ad363db775a655e3344a7891`.
Both staged using existing G2-07 public local locator helpers, no friend
flags/producer source imports, no distribution. Same attested archive key
`4983302686c9ab909dc575eb02e161470801a9e4c30cb56c2f4c942f1c925999`
SHA256 `bcff676bb9076582524c7a6eb0f85a7a6e47784d16552b9b89e4784fc8bb3e5f`,
unchanged dylib SHA256
`132e23ae2c96ff33e9b74e27a6f5de44c01dac7ee8b525a7ddefaef3cfe32fc5`.
Existing Native linker cache warnings nonfatal.

Actual independent public JVM and Native Amper
[sample](../../spikes/g3-03-lid/README.md) identical decisions (same
G1-01 candidate set, public order zh-Hans,en,yue vs C en,zh-Hans,yue):

| Fixture | Frames | Default 0.5 decision | Confidence | PCM SHA256 |
| --- | ---: | --- | ---: | --- |
| en | 120640 | Detected en | .87796277 | 06cc04ae48489b7b21000a2c3bfb6f21d687757791824dd16a5288998aaeed3f |
| zh | 89280 | Detected zh-Hans | .9617318 | 0a61d6c89eefb984c3bbccde0fb95497e5a1b3508f3f2c70da9996a5faf5d695 |
| yue | 78720 | Uncertain LOW_CONFIDENCE, yue | .29494447 | 113c076249fe0c8bae24544b93c0d3ba9a764ad3064e1fd2e67d663165f9af54 |
| silence | 32000 | NoSpeech | — | eec19bc6af0b3b6dfb97a08782c65f4bb3c3203e789a015d2008b0d689ad08be |

These probabilities match the prior recorded G1 float results; no new
quality tuning. Actual threshold .2 detects yue; 1.0 returns en uncertain;
zh-Hant listed first yields zh-Hant at .9617318; default local list detects
en; unknown candidate reports NO_SUPPORTED_CANDIDATE/0 before claiming
single-use input; valid attempt thereafter consumes it once. Exact bounded
synthetic silence cap 479744 PREFIX_INCONCLUSIVE (no next emission pulled);
normal silence EOF NoSpeech. Cancellation in suspended source no success,
model reused, external close cancels owned detector while sibling survives.
Exact ASR still real, raw config without optional lid reports no capability
and typed Unsupported, Auto remains typed Unsupported. Both printed
`PASS public TinyLID candidates/threshold/no-speech/prefix/cancel/close/exact ASR`.

Exact committed common projection network denied **73/73**; actual linked
Native regression executable **78/78**; CI Python **28/28**. Four new
deterministic tests: bounded class metadata/rename and truncation,
EOF padding/misalignment and horizon, ordered/default/unknown candidate
and threshold/returned variant, admitted fake native-call close barrier
(wait-before-dispose, no success, sibling unaffected). Actual source/test
byte identity against built scratch; sample Main byte identity (PCM reader
only trailing blank trimmed after first compiler run). No actual forced
C interruption, large corpus, threshold calibration, Android/Wasm or
other host support claim. Scoped current supported Mac adapters and
frozen standalone detection satisfy #28; #32 Auto and platform/publication
gates remain.
