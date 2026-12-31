# G3-01 offline ModelStore core

Implementation `b1e53a3c68eba11dbfbc93fae579c66455e85b7c`. Actual macOS
ARM64 27.2.1 (26B131), Xcode 27.2 (27B52), Rust 1.98.0, Kotlin Toolchain
0.15.0/Kotlin 2.5.0, previously pinned Temurin 21.0.12+8 and provisioned
25.0.5.1+2 Native runtime. All tests local in dedicated scratch, isolated
existing caches, network denied. No models acquired or distributed.

- Platform-neutral manifest snapshot validates exact roles, positive byte
  sizes, SHA-256 syntax, revision key and language list. ByteArray source
  takes an owned snapshot; local files use bounded 64 KiB streaming with
  standard JVM MessageDigest and Apple's CommonCrypto SHA-256 (built-in
  Kotlin Native package `platform.CoreCrypto`). No dependency added.
- Existing private, physically resolved directory chosen by host. Revision
  creation is exclusive, no overwrite; verify copied bytes and exact
  manifest receipt, then exclusive `ready` directory is the final commit
  point. Readers require ready+receipt+files. Abort cleanup only known owned
  files and new directory, no recursive deletion, repair or crash durability.
  Re-open re-verifies and `openTinyAsr(installed)` compares actual language
  capabilities. Trusted manifest/local filesystem, not protection against
  concurrent hostile edits or host changes after verification; no freeze.
- `native-build/build.py prepare --source <pinned>` and actual
  `./kotlin --shared-cache-dir=<isolated> build -m tinyasr-kmp -p jvm`
  and `-p macosArm64` in source-only scratch. Actual main/test compiled on
  both; Native linked regression executable succeeded. Reused the same
  previously verified JDK25 provision-state files as G2-07 Native.
  Initial Native compile revealed the platform package spelling
  `CoreCrypto`; corrected, no download. Existing Native linker warnings
  nonfatal.
- Actual JVM JAR 1,227,053 bytes SHA256
  `9bff97c8b3cb60bd5ea26e3a698e1f05e2a63c462049bc36f1a32a681371550d`.
  Main Native KLIB 245,697 bytes SHA256
  `ee9b2780426d8d769b935b914ad9dcfa2121f7748268c362b75a515394b0bf0e`;
  cinterop 7,429,184 bytes SHA256
  `262e21cd88f6e360da02f62f1817d76a7d04e549081a54a394c84915e6d5caad`.
  Both verified using existing G2-07 scratch staging helpers; identical
  attested native archive key `4983302686c9ab909dc575eb02e161470801a9e4c30cb56c2f4c942f1c925999`
  and SHA256 `bcff676bb9076582524c7a6eb0f85a7a6e47784d16552b9b89e4784fc8bb3e5f`.
  JVM dylib unchanged. No root KMP publication or release.

## Actual ordinary public consumers

[Sample and commands](../../spikes/g3-01-model-store/README.md). Independent
Amper JVM and Native app copies consume only their staged actual public
artifact, no friend flags or producer source imports. Both printed
`PASS ModelStore offline bytes/files/revision/integrity/reopen/public FILE/LIVE`.

Actual tiny synthetic byte installation tested SHA256 known answer for
`abc`; source ByteArray mutation after construction had no effect. Wrong
revision, missing revision, corrupt input rollback, duplicate install
no-clobber, different manifest, same-size corrupted installed file, stale
InstalledModel re-open corruption, missing file, same-byte symlink file and
symlink root all rejected typed as expected. Actual real decoded pack:

| role | bytes | SHA256 |
| --- | ---: | --- |
| asr | 36923569 | 93d31b5893148bc52012611ad0075fd84d1b51eee5b32bac8fca39fa1c8afdf3 |
| vad | 2204103 | f6f4407b41e05e277e7f5cfd9b9ae957b1dfe763c6076a934734c0b448e09b31 |
| paragraph | 809036 | 0a1d94dd4580a67ba3a38946ff66681e2640bf02e411604410a12b6103896ac9 |

Trusted pack key `0b8ad96c026b90e3d47e20fa2b3d7b0c87a68239-en-es-it-pt`
from existing G0 pin and G0-04 language/format evidence. Both installed
copies independently rehashed exactly as above; manifest receipt identical
SHA256 `08b43b175d7862a18409404146fb5b90305cf00910ef22c3c2d5b2b8b7007f75`.
Actual real model capabilities en/es/it/pt matched manifest. Existing English
16k f32 fixture SHA256
`06cc04ae48489b7b21000a2c3bfb6f21d687757791824dd16a5288998aaeed3f`;
FILE/LIVE each 17 units. No quality benchmark.

Exact committed common projection under network denial
`python3 ci/validate.py common-test --work <scratch> --local-cache <isolated>`:
**64/64**; includes three new deterministic fake transaction/immutability
tests. Actual linked Native test executable: **68/68**. CI Python unit
tests **28/28**. All production source/test bytes match compiled scratch;
consumer Main sources byte identical. Mac offline core satisfies scoped
#24 acceptance; Android/Wasm actuals explicitly Unsupported, untested
other hosts, broader model download/cache, Auto/LID and #19/#22 full
publication/device gates remain. No change to core public task contract,
no remote publication or hardware access.

## Independent review correction

Commit `bf343e83d6bc349f32431a5dd2a768949c9258c9`: Native previously
opened the last path before checking the opened handle's regular-file type.
A stable nonregular path could therefore invoke an unintended special-file
open. Native now lstat-checks regularity before any open, matching JVM,
and retains O_NOFOLLOW/O_NONBLOCK plus post-open fstat. No stronger
concurrent hostile-writer security claim. Added actual Native regression
using a newly owned temporary directory, synthetic FIFO and regular file,
checking rejected nonregular paths and successful regular read. No real
device/special-device probe. Fresh network-denied Native build/test
**69/69**; unchanged common 64/64 and JVM/CI evidence. New verified main
Native KLIB 246,038 bytes SHA256
`98ef9711965b80716269f166b2420160cf88bf49ad8ff628723513d4a6ac5d39`;
cinterop KLIB, embedded attested archive, JVM JAR unchanged. Newly staged
ordinary Native public consumer in another scratch locator/store repeated
`PASS ModelStore offline bytes/files/revision/integrity/reopen/public FILE/LIVE`.
No broader changes.
