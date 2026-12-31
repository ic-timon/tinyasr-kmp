# Desktop JVM runtime selection (Related #37 and #39)

Useful shared loader preparation, not a Linux or Windows supported-target
claim. Existing Mac ARM64 producer, C ABI10 attestation, package script,
resource names, default targets and strict same-codeSource JAR admission
unchanged. Fixed JVM OS/architecture resource candidates:

| JVM target | Exact library entry below tinyasr/runtime/ | Scope |
|---|---|---|
| Mac ARM64 | macos-arm64/libtinyasr-jni.dylib | existing verified |
| Linux x64 | linux-x64/libtinyasr-jni.so | no packaged artifact |
| Linux ARM64 | linux-arm64/libtinyasr-jni.so | no packaged artifact |
| Windows x64 | windows-x64/tinyasr-jni.dll | typed unsupported, no DLL extraction |

Each recognized leaf requires its exact matching manifest.txt and library,
two entries only; missing platform resource is typed unsupported, no
search or cross-architecture fallback. Linux shares existing trusted
POSIX temp ancestry/private extraction, same digest and ABI loading path
only for a matching trusted leaf produced by future verified packaging.
Additional identity gate checks little-endian ELF64/ET_DYN, version,
header size and e_machine (62 x64 /183 ARM64). This is **not** full ELF,
dependency, loader or glibc compatibility validation. Actual native
leaf producer must independently prove dependencies, glibc floor,
ABI and both hosts. No Linux artifact included. Windows has distinct
resource name but explicitly rejects admission before codeSource,
extraction or load; Windows ACL and mapped DLL lifecycle require real
host implementation and validation. No system/shared native library
search or arbitrary DLL path.

## Actual scoped regression

Mac ARM64 27.2.1 (26B131), Xcode27.2 (27B52), Rust1.98.0, pinned
Toolchain0.15.0/Kotlin2.5.0, Temurin21.0.12+8. Existing isolated
dependencies only, all build/test/consumer execution network denied.
`native-build/build.py prepare` on pinned source, actual
`./kotlin --shared-cache-dir=<isolated> build -m tinyasr-kmp -p jvm`,
existing `spikes/g2-07-public-jvm/stage-jvm.py` to local isolated artifact.
JAR 1,399,969 bytes SHA256
`bc06624917e72a49f67c10a8607184369b73e9de831fa2b37ab56a9f9ab35c90`.
Existing verified dylib unchanged
`eef60c4e5084a8d1443069e2985bfc157b0a8415fc0abcf4697f5e031fafd216`;
same archive key `4983302686c9ab909dc575eb02e161470801a9e4c30cb56c2f4c942f1c925999`,
ABI10, 12 exact exports and existing signature/dependency checks.

Actual targeted `python3 scripts/test-project.py -p jvm -m tinyasr-kmp
--include-classes=tinyasr.internal.jni.JvmRuntimeTest` using explicit
isolated cache **8/8**, no skips/aborts. Existing Mac extraction
permissions, manifest, duplicate/damage/safe ancestry and simultaneous
extraction tests; new pure exact selector/resource and synthetic ELF
positive/wrong machine/class/endian/type/header rejection. None is a
Linux load. Existing ordinary source-free
[g2-07 public JVM sample](../../spikes/g2-07-public-jvm/README.md)
consumed only staged actual JAR, pinned English ASR/VAD/TinyPar and PCM
identities in [G3-05](G3-05-context.md), no friend/producer/native tools:
actual public FILE/LIVE/chunks/cancel/reuse/close/self-close/external-close
all passed. One existing finite fixture, no quality/performance matrix.

## Blockers

Connected environment inventory only Mac online, cloud offline; no
Linux/Windows host selected. Approved isolated Rust1.98.0 has
x86_64-unknown-linux-gnu and x86_64-pc-windows-gnu/MSVC std, but no
aarch64-unknown-linux-gnu; no known pinned Linux cross linker/sysroot,
glibc floor or Windows cross linker/SDK in current approved PATH.
No new toolchain download or host access. Actual Linux x64/ARM64
JNI producer and glibc/dependency audit plus ordinary real-host inference
and independent consumer, Windows x64 DLL producer/ACL lifecycle plus
real host inference remain unverified. No #37/#39 closure, other gates
and no release or support claim.
