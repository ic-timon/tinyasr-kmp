# G3-05 task context and optional TinyPar

Implementation `c68749cd01b6b4b72fa2cad003f518e58744e03b`. Actual Mac ARM64
27.2.1 (26B131), Xcode 27.2 (27B52), Rust 1.98.0, Kotlin Toolchain
0.15.0/Kotlin 2.5.0, existing Temurin 21.0.12+8 and Native compiler
25.0.5.1+2. All runs used existing isolated local pinned inputs and external
network denial. No downloads, hardware, recordings or artifact publication.

## Implementation

Additive provisional `RecognitionContext` on FILE/chunks/LIVE options.
Three raw UTF-8 fields (4096 bytes each, no invalid Unicode/NUL), finite
score; nonpositive delegates default to pinned C. The pinned header
comments say default 1.5 while actual `src/context.rs` constant is 1.3;
no numeric default promise. Context is evaluated solely when the selected
ASR session/file is created, before PCM push, through the actual
`tinyasr_session_set_context` / `tinyasr_file_set_context`. All-null/all-empty
clears via same C API; each task has a new native child, no retained model
context or second PCM consumption. Invalid context is rejected before
claim or Auto detection/no-speech in both local and catalog tasks. No
automatic context logging/persistence, no text injection by wrapper.

TinyPar remains optional, explicit verified `paragraph` role; C
`tinyasr_set_para_file` only at model open. Absent disables formatting.
Existing common reducer preserves actual raw timed units, join/newline,
Replace and ordered EOU; no per-task shared-model mutation, no fake
formatting or EOU generation. EOU is independent of completion. Current
fixture did not generate newline units; no claim that formatting always
adds breaks. Existing synthetic reducer covers joined newline and changed
Replace history.

Private JNI symbol changed from createSession to createSessionWithContext
to fail safely on incompatible old shared library; Kotlin internal wrapper
retains old call form. Exact allowlist still 12 exports, no test hooks.
ABI10 static archive unchanged key
`4983302686c9ab909dc575eb02e161470801a9e4c30cb56c2f4c942f1c925999`,
SHA256 `bcff676bb9076582524c7a6eb0f85a7a6e47784d16552b9b89e4784fc8bb3e5f`.

## Actual artifact and public regression

Existing offline source prepare + actual Amper `./kotlin --shared-cache-dir=<isolated> build -m tinyasr-kmp -p jvm`
and `-p macosArm64`; linked Native test executable. G2-07 staging scripts
verified local JAR 1,396,461 bytes
`aa474c7e8025011babe8b271be78cc606beee608643295c018dd3c389d80fff1`,
production dylib `eef60c4e5084a8d1443069e2985bfc157b0a8415fc0abcf4697f5e031fafd216`,
Native leaf KLIB 347,666 bytes
`f99019003030e88a47c10b4fbbb26441b34c858b3b5f5d2cf422903281b865c0`,
cinterop 7,429,181 bytes
`7353324817d7c3331f60528fe4f0f97b9aa5e1189afd8323050cad12494b5722`.
No root publication.

Actual ordinary source-free [consumer](../../spikes/g3-05-context/README.md)
on both JVM and Native, no friend/producer source. Rebuilt exact same
sample against local staged artifacts, initial and stricter assertions
passed. Existing locked en ASR, VAD and LID hashes per
[G3-03](G3-03-public-lid.md); TinyPar 809,036 bytes SHA256
`0a1d94dd4580a67ba3a38946ff66681e2640bf02e411604410a12b6103896ac9`.
Pinned licensed en PCM SHA256
`06cc04ae48489b7b21000a2c3bfb6f21d687757791824dd16a5288998aaeed3f`,
existing synthetic silence, derived en-repeat SHA256
`6db2815eb04ffd680b87ea335cb6b49e275f84ef118b05e8b8e18691411586ed`.
See [fixture attribution](../../tests/fixtures/NOTICE.md). Both actual
consumer outputs:

    Context FILE set/clear: baseline=17, biased=17, changed=true, cleared exact
    Context LIVE set/clear: changed=true, cleared exact
    TinyPar FILE units=68; LIVE units=68, EOU=9; plain EOU=9; timed raw words unchanged
    PASS context set/clear, optional TinyPar, EOU and preclaim validation

The explicit context actually changed recognized timed units in both
modes (not a claim of improved accuracy). All-empty context and following
default request restore exact baseline units; Auto with context matches
explicit same-mode units. Invalid score, NUL and oversized UTF-8 options
rejected in all three tasks before collecting one-shot silence, then valid
Auto still consumes that source exactly once. Repeated English with
paragraph absent/present matches all raw final timed units independently
per mode, EOU list exact, revisions increasing and one successful
terminal each. Context only tested on the installed English model; no
bias quality or arbitrary-language outcome promise.

Fresh actual direct C reference using prior `spikes/g1-01/reference.c`
compiled with `clang -std=c11 -O2 -Wall -Wextra -I <pinned-include>
reference.c <verified-static-archive> -framework Security -framework
CoreFoundation -o <scratch/reference>` and run on exact repeated
English PCM, same local pinned model/VAD/LID/optional TinyPar. This
distinguishes native raw events (public API intentionally snapshots, not
raw event literals): both unformatted rounds partial64/commit4/EOU9,
no Replace; formatted round same plus one finish Replace68. Actual
timed words and EOU preserved by public consumers; no claim of byte-identical
wall-clock partial cadence. Reference report SHA256 (includes elapsed times)
`8108adcbcc6ec1bb6e0bc922d9fa2cea8a4a23947543edb4cdfb744d2cb3e2c9`.

Exact committed common projection **77/77**, linked Native **82/82**,
CI Python **28/28**. Bounded UTF-8/nonfinite validation added. Source/test
bytes match built scratch and final consumer sample. Both Android ABI
strict JNI link-only checks with existing attested archives pass renamed
12 exports and four 16384 PT_LOAD alignments; no Android runtime/APK/device
claim. All other unsupported-platform and #19/#22 release gates unchanged.

Android link commands: `python3 native-build/jni-link.py --target
android-arm64-v8a --archive-dir <verified-existing-arm64> --output
<scratch/libtinyasr-jni.so>` and corresponding `android-x86_64` with
explicit isolated pinned Rust toolchain. Linked SHA256 arm64
`b12b4feb89f348af5295f8b28d8eaa7dc91de6c4f5169d6956ebc60d254db256`,
x86_64 `aac7841095f2d5a974f276a51694ab7df900211cbab37bea1a8c6b4691a8f2f5`.
