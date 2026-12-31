# Platform evidence matrix

G0 engineering foundation. Evidence tiers in the [plan](plan.md) apply to
the actual ASR capability (P0 no evidence, P1 build, P2 packaging/link,
P3 contract test, P4 real-model inference, P5 independent SDK consumer).
G0 stub/bootstrapping evidence is listed **separately**; it is not an ASR
evidence tier. This table retains the G0 baseline except the explicit iOS
compile/link update below; no stable platform promise.

| Target / runtime | Main scaffold | Separate G0-03 toolchain evidence | ASR / microphone |
|---|---|---|---|
| JVM macOS ARM64 | jvm configured; host tests pass | JNI stub native JAR independent Toolchain and Gradle consumers returned 42 | P0 / P0 |
| macosArm64 Native | configured; host tests pass | Rust static + cinterop stub independent app returned 42 | P0 / P0 |
| Android arm64-v8a | android configured; host unit tests pass | AAR/APK JNI ELF 16KiB and actual 16KiB arm64 emulator stub 42 | P0 / P0 |
| Android x86_64 | android configured | AAR/APK JNI ELF alignment, no x86_64 device runtime | P0 / P0 |
| wasmJs | configured; test sources compile, runtime not verified | KLIB compile; separate version-coupled Web assets browser Worker 42, not implicit KLIB resource injection | P0 / P0 |
| Kotlin/JS browser | not configured | Planned JS + Worker architecture, no SDK wrapper yet | P0 / P0 |
| iOS device / simulator ARM64 | configured; actual Apple SDK builds/link | [Public KLIB link-only evidence](evidence/G4-01-ios-public.md); real device/simulator separately gated | P2 / P0 |
| macOS x64 JVM/Native | not configured as dedicated host/Native target | candidate | P0 / P0 |
| Linux x64/arm64 JVM/Native | no dedicated host/Native target | candidate; actual Linux host and runtime still required | P0 / P0 |
| Windows x64 JVM/Native (mingwX64 candidate) | no dedicated host/Native target | candidate; actual Windows host and runtime still required | P0 / P0 |
| Windows ARM64 | not configured | candidate JVM only, no Native promise | P0 / P0 |

Tablet form factors share the corresponding OS/CPU target, not a new SDK
ABI; capture permissions, lifetime and real device behavior still require
their own evidence. The JVM fragment alone does not establish native runtime
availability on another OS/architecture.

Actual G0 evidence: [original experiment](evidence/G0-03.md),
[approved adapters and consumption](evidence/G0-03-adapters.md),
[fixture and model metadata](evidence/G0-04.md). For cross-host release
requirements see [#37](https://github.com/ic-timon/tinyasr-kmp/issues/37),
[#39](https://github.com/ic-timon/tinyasr-kmp/issues/39),
[#40](https://github.com/ic-timon/tinyasr-kmp/issues/40),
[#41](https://github.com/ic-timon/tinyasr-kmp/issues/41).
A same-host slice merge is not cross-host proof. No publishing until real
platform gates plus release engineering pass.
