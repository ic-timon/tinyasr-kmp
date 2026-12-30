# G2-06 follow-up: strict full runtime schedule

**Device-independent preparation only.** Related to #19; see original
[G2-06 actual runtime evidence](G2-06.md). No new device, AVD,
runtime permissions, models, recordings, downloads, or releases were
used. The physical ARM64 and actual x86_64 runtime gates remain
outstanding, and cross-host parity remains unresolved.

## Historical observed data

The original #67 reference and raw files and legacy comparator remain
unchanged. Offline validation checks their committed SHA256 hashes,
and parses all 1,714 JNI call rows against the five pinned fixtures
(en/zh/yue/silence/en-repeat), both modes, 1,600-frame blocks and actual
tail. Frame offsets are **inferred** from historical JNI ordering;
they were not logged. Direct C historical FILE emitted non-null
packets, not actual null/void calls. Its measured phase/frame-end and
non-null raw UTF-8 packet strings match JNI in all 10 comparisons
(lexically exact, not merely equal parsed JSON), as do final units.
The historical full direct FILE schedule is therefore NOT_MEASURED.

Strict Mac final comparisons remain 6/10 exact; failures are English
FILE timing (unit index 3), Cantonese LIVE text (0), long English FILE
timing (3/34/37), and long English LIVE timing (28/62). No tolerance,
tokenization or acceptance-policy changes. Historical re-check exits
2 with INCOMPLETE_HISTORICAL, not a new full runtime pass.

## New complete trace format and verification

The test app logs every actual JNI push/next/finish, including
FILE void/null, with mode, fixture, zero-based call, input/finish phase
and exact frame start/count/end. The new direct C producer uses pinned
ABI 10, TinyPar, explicit single-thread setting and same fresh
fixture/session schedule, preserving raw JSON as strings. No extra
unobserved EOF probes or synthetic historical records. Host retrieval
uses exact bytes and records interrupted retrieval rather than masking
it. Actual runtime generation of these v2 records has not yet run.

Offline validation rejects absent/extra/reordered or truncated
calls, wrong frame boundary, phase and sequence, impossible null/void
semantics, malformed/duplicate/non-finite JSON, invalid timed units,
wrong digest, incomplete retrieval marker and mismatched declared
same-device provenance. Review correction aligns packet limits with
production NativeEventParser: depth 64 (including ignored fields),
1,024 live events, aggregate 65,536 timed units and 1 Mi UTF-16 text
code units per packet, 4 Mi UTF-16 JSON chars plus the transport's
existing 4 MiB byte cap. EOU requires finite nonnegative representable
time and probability [0,1]; unit times must likewise convert to
finite Kotlin Duration. Empty text remains valid on the wire as in
production. Structural depth is checked before recursive JSON parsing.
Identically malformed full triples fail as invalid (2), not parity
success. Exact final text, start/end, join and unit
count are compared and differences classified by unit index. Exact
same-device complete schedule and parsed packet equality are required;
raw bytes also receive per-call SHA256 and a full schedule digest.
The unchanged cross-host criterion is exact final units; cross-host
raw-call equality is additional diagnostic, not a new approved parity
policy. Manifests bind actual local artifact/trace hashes, fixed input
hashes and declared identities but cannot independently prove hardware,
observations or that the binary was executed. Synthetic declarations
are explicitly not actual runtime evidence. See the
[runbook](../../spikes/g2-06-android-runtime/README.md).

## Actual offline verification

Mac ARM64, macOS 27.2.1 build 26B131, Python 3, Xcode 27.2
(27B52), Android NDK 28.2.13676358, Android SDK 36, Temurin
21.0.12+8, Kotlin 2.5.0 compiler from pinned Toolchain 0.15.0
isolated cache. Used existing isolated attested archives and #18 AAR.

- From `spikes/g2-06-android-runtime`:
  `python3 -m unittest -v test_strict_compare test_validation`:
  **16/16** passed (13 new tests, 3 existing); includes changed
  hash/artifact, retrieval error, missing/extra/reordered, frame
  offset, phase/tail, null and void, invalid JSON and unit and join,
  matching malformed EOU/deep triples, packet resource limits, UTF-16
  aggregate text and finite durations,
  synthetically valid complete triple, valid partial mismatch with
  unchanged final, cross-host changed text, and exact classification.
- `python3 strict_compare.py --historical --receipt "$scratch/historical-receipt.json"`:
  expected exit 2, after review correction receipt byte-identical; actual historical available PASS / full FILE
  schedule NOT_MEASURED / strict Mac final FAIL; generated receipt SHA256
  `5077fdadd7631e58ac61619e0bf7f43dad49b568e98920867682a0984c2d04a8`.
- A no-device Java reflection probe using the existing pinned Kotlin
  2.5.0 stdlib `DurationKt.toDuration(double, SECONDS)` and
  `isFinite-impl` verified 4611686018427386/7387 seconds finite,
  4611686018427388 seconds and 1e100 seconds infinite (matching bounds).
- `python3 test-reference-v2.py --header "$archive/include/tinyasr.h"`:
  actual C producer + explicitly inert ABI stub with ASan/UBSan passed
  1,601 synthetic zero frames, exact tail/phase/null and raw escaping
  (including Unicode). No real model inference in this test.
- Existing `compile-harness.py` with SDK36 android.jar, pinned
  Java/compiler cache and AAR
  `ba89bba861bc3855b708d25c505b3d07db3aa619c87e4ece456d4beee8f452e2`:
  ordinary no-friend compile rejected internal visibility; explicit
  friend compile passed; nested code JAR
  `c6cf080d9702ea1e757fe6c45286cbe9ed9c0166189f7705c603031f33723c15`;
  test harness JAR
  `0048a7bdb324b92ad87876da6f20805556e491c813419113a34e97e2d280dff3`.
  No new APK assembly or actual app run.
- Actual new reference C binary linked independently on Mac ARM64
  and for Android arm64-v8a and x86_64 using existing attested native
  archives. Pinned header SHA256
  `56637eb7785bbe79e38f97dc445ff47773f4f24ae1aa18bf379d1aec177962d5`.
  Android NDK API23 compilers with `-O2 -std=c11 -D_POSIX_C_SOURCE=200809L
  -Wall -Wextra -Werror -fPIE -pie -I "$archive/include" reference-v2.c
  "$archive/libtinyasr.a" -Wl,-z,max-page-size=16384
  -Wl,-z,common-page-size=16384 -Wl,-s -ldl -llog -lm`.
  LLVM readelf verified ELF machine, PIE interpreter
  `/system/bin/linker64`, all four PT_LOAD aligned 0x4000 for each.
  Mac `xcrun clang -arch arm64` with same common compile args,
  attested Mac archive, `-framework Security -framework CoreFoundation`.
  None of these three reference binaries was executed.

| Linked reference | SHA256 |
|---|---|
| Android ARM64 | e436ac3a8a6c19aae790b61eb3795c401df91ca9a7c8b91076cf6ab8e7e1785b |
| Android x86_64 | 5bc58ca5326b59e6d7ac46408faa5b14234a02ed9f0d93e8302175cc6a344888 |
| Mac ARM64 | c33966120ff0562d844981700af516b2add3f11faf21dd1dcf2dabc2318a97a6 |

No artifacts/binaries committed. The next real run needs separate
authorized target access, independently verified full provenance,
actual v2 JNI and direct C comparisons, independently observed LID,
repeatability/cancellation/close/foreground-background lifecycle and
physical/architecture/page-size evidence. No public SDK support or
release claim follows.
