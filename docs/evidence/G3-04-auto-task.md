# G3-04 automatic-language public task flow

Implementation `818cd907b834badedf82878e487d79d1124fe30a`;
review correction `25590d967c3b3db01a1a170777b2bcbba26b221e`. Actual Mac
ARM64 27.2.1 (26B131), Xcode 27.2 (27B52), Rust 1.98.0, Kotlin Toolchain
0.15.0/Kotlin 2.5.0, existing Temurin 21.0.12+8 and prior verified
Native compiler 25.0.5.1+2. Existing isolated caches, external network
denied. No new asset acquired or device accessed.

- Existing one-pack API now supports Auto with optional TinyLID. Explicit
  provisional `List<InstalledModel>` catalog rejects overlapping exact
  language ownership and multiple LID packs, sequentially preflights each
  verified pack's actual runtime metadata, then closes preflight models.
  Per task opens detector pack for actual LID; if selected language is from
  it, reuses that pack; otherwise closes detector before opening actual
  selected pack. No retained catalog model, model download or cache budget,
  no guessed priority or mixed-language/code switching. Existing single
  local configuration and installed model calls preserved.
- Original source is claimed exactly once; rendezvous handoff, fixed
  real prefix buffer, boundary suffix, at most one pending producer chunk.
  Replays original real frames exactly then continues same source through
  unchanged canonical PCM ingestion; detector-only EOF zero padding never
  reaches ASR. FILE/chunks 479744 real frame prefix, LIVE provisional
  128000 (8 seconds of supplied audio), aligned to 512 VAD block. This
  bounds buffered input/supplied duration, not wall-clock latency of
  stalled source, model loading or execution. No early-decision tuning.
- Explicit candidates must be exact installed codes and supported LID
  classes; default sorted installed codes, no silent unknown filtering.
  Uncertain result without fallback throws LanguageUncertain; valid
  explicit fallback keeps uncertainty and reports selected language.
  Normal EOF NoSpeech emits one terminal null-language result without
  starting ASR. Prefix no-decision is PREFIX_INCONCLUSIVE, never full
  no-speech. Detection metadata included in FILE via Completed/transcript,
  every LIVE update. Managed task lease spans selection, replay, session
  and downstream delivery; external close cancels and awaits owned work,
  no forced synchronous native interruption or unrelated sibling cancel.

Actual network-denied native source prepare and Amper build
`./kotlin --shared-cache-dir=<isolated> build -m tinyasr-kmp -p jvm` and
`-p macosArm64`; main/test compiled and Native test runner linked.
Existing JDK25 provision-state reused as in G2-07; Native linker cache
warnings nonfatal. Actual verified JVM JAR 1,391,589 bytes SHA256
`608a70c12c7e5a9f0bdd5f32d6bf1f16e08d8bdc795d3241844cd24ef64058b9`;
Native main KLIB 342,178 bytes SHA256
`fffa82fa51f94a667feb027fc5f85e40197a87f941b035b2e6a91ad3f02a7f24`,
cinterop 7,429,185 bytes SHA256
`6dc57d7269c8ef41f8c7ba181ca559966fdd1de2444ee8b73726927fed7b2ecc`.
Existing G2-07 local staging checks passed; unchanged attested archive key
`4983302686c9ab909dc575eb02e161470801a9e4c30cb56c2f4c942f1c925999`
SHA256 `bcff676bb9076582524c7a6eb0f85a7a6e47784d16552b9b89e4784fc8bb3e5f`,
unchanged JVM dylib and ABI10. No root KMP publication.

## Actual ordinary public consumer on both Mac targets

[Sample and commands](../../spikes/g3-04-auto/README.md). Independent
Amper JVM and Native apps consumed only staged public artifacts, no producer
source/friend flags. Host installed existing pinned English+LID/VAD pack
(as in G3-03) and second Mandarin ASR pack, 49,852,403 bytes SHA256
`77e634e6b16298862169df056b9f279dc9d4fd13f982eccc4f690c86a35e1bdd`,
actual manifest zh-Hans/zh-Hant. Existing English, Mandarin and silence
PCM hashes in [G3-03](G3-03-public-lid.md); no new corpus. Both actual
public consumers printed:

    Auto selected en 17 FILE units; zh-Hans other pack 11 FILE units
    LIVE fallback exact replay 17 units, 128000 examined frames
    PASS public Auto FILE/LIVE/chunks multi-pack selection/replay/fallback/no-speech/cancel/close
    PASS invalid beam bounds before PCM claim (single pack/catalog, Exact/Auto/unsupported candidate)

- Single pack Auto FILE exact explicit English units. Catalog overlap typed
  rejection, actual English and **other Mandarin pack** selected; both FILE
  timed units/chunks and Mandarin LIVE final confirmed units exactly equal
  explicit same-mode results. Actual selected language and detection visible.
- Low-confidence threshold 1.0 no fallback typed LanguageUncertain; explicit
  fallback en retains uncertainty and exact same explicit units. Candidate
  outside catalog rejected before source attempt; original single-use source
  then valid Auto once, repeated attempt InputConsumed.
- Independent review reproduced invalid beam options returning a false
  successful Auto NO_SPEECH despite exact requests rejecting them. Shared
  task validation now rejects out-of-range beam width (valid null/0..64)
  before selection/PCM claim in both entry points. Actual public regression
  exercises FILE/chunks/LIVE with Exact, Auto and unsupported Auto candidate;
  no source starts, then the same single-use source is accepted once with
  valid options. Both Mac consumer artifacts rebuilt and rerun.
- Full silence FILE and LIVE no-speech terminal null language/no units;
  128000 synthetic silent frames + existing English fixture crosses LIVE
  cap in caller chunk, no-fallback uncertain; explicit fallback en continues
  same original source and produces exactly same explicit LIVE final
  17 timed units. Deterministic unit test also compares every original replay
  sample and frame index across an actual boundary crossing, one claim;
  EOF padding present only on detector copy and not on replay.
- Actual cancel while source pending before selection, then owner reuse;
  external catalog close while selected LIVE consumer suspended, task
  cancelled and unrelated sibling remained active, subsequent use closed.

Exact committed common projection (network denied) **76/76**, actual linked
Native **81/81**, CI Python **28/28**. Three new common tests for exact prefix
boundary/continuation/replay once, EOF padding and visible selection/fallback,
and shared beam width bounds.
All source/test bytes match compiled scratch, both consumer Main bytes match.
No broad ASR quality benchmark, mixed-language support, other platform
actuals, Android device gate, public publication or release claim. Scoped
current Mac automatic-language task acceptance #32.
