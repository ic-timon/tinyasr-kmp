# Platform evidence matrix

Checkpoint: 2027-01-01. The [plan](plan.md) defines P0 no evidence,
P1 compile, P2 package/link, P3 contract tests, P4 actual model inference
and P5 independent SDK consumer. These describe evidence for a specific
slice, not support commitments or released packages. Audio and ASR are
separate. Full acceptance may require additional real targets, current
artifact/runtime checks and privacy gates even where local P4/P5 evidence
already exists.

| Target | ASR actual scope | Optional audio actual scope / remaining gate |
|---|---|---|
| JVM macOS ARM64 | Local P4/P5: [real public SDK](evidence/G2-07-public-jvm.md) and [v2 bundled model JARs](../model-packs/jvm/README.md), actual task/cancel/reuse | [Public factory](evidence/G8-mac-jvm-factory.md) no-device consumer; separate [physical foreground positive validation](evidence/G8-03-macos-privacy-acceptance.md), current public identity and privacy negatives open (#21/#26) |
| macosArm64 Native | Local P4/P5: [real public SDK](evidence/G2-07-public-native.md) and [Apple v2 bundles](../model-packs/apple/README.md), actual Auto and optional paragraph | [Public factory](evidence/G8-mac-native-factory.md) no-device consumer; separate positive physical validation and earlier HostInactive attempt, current physical/privacy gate open |
| Android arm64-v8a | P2 ordinary [public SDK/AAR/APK](evidence/Android-public-adapter.md) and [v2 model packs](../model-packs/android/README.md); actual local P4/P5 supplemental 16KiB ARM64 emulator [ordinary public SDK probe](evidence/G2-07-android-arm64-sdk.md) with default v2 packs, plus historical [internal JNI/reference](evidence/G2-06.md). Physical ARM64 + x86_64 + complete strict trace required (#19/#22) | [AudioRecord public adapter](evidence/G8-android-audio.md) compile/package-only, no actual device permission/capture (#23/#26) |
| Android x86_64 | P2 same verified AAR/APK dual JNI 16KiB; actual x86_64 emulator not measured (#19/#22) | Compile/package-only, no hardware or permission behavior |
| iOS ARM64 device | P2 [core KLIB](evidence/G4-01-ios-public.md) and [v2 model pack](../model-packs/apple/README.md) link-only. No physical iPhone/iPad inference | [AVAudioEngine host adapter](../spikes/g8-05-ios-audio/README.md) compile/link-only, no mic/session/permission execution (#47/#26) |
| iOS Simulator ARM64 | Local P4/P5: actual [standalone](../spikes/g4-01-ios-simulator/README.md) and [normal UIKit host](../spikes/g4-02-ios-host/README.md), previous normal-host FAIL then measured PASS; newer v2 packs link/package-only. #36/#42 closed for this scope, not device proof | Same compile/link-only audio; simulator SDK recognition is not microphone/physical permission proof |
| Browser `wasmJs` (Kotlin/Wasm) | Development-only P4/P5 on actual isolated Chromium: [public typed consumer, Auto](../spikes/g5-04-web-auto/README.md), [v2-style optional shared packs](../model-packs/web/README.md) and [context/TinyPar](../spikes/g5-04-web-context/README.md). Uses pinned upstream non-release Wasm; fresh Rust Wasm API10 works but byte reproducibility blocked (#30); #33/#35/#40/#45 open, Safari/mobile untested | [Public optional audio](../spikes/g8-06-web-audio/README.md): actual typed SDK inference with fake media and bounded transferred PCM only; no actual getUserMedia, AudioContext scheduling, hardware or permissions (#48/#26) |
| Kotlin/JS IR browser | Not configured; do not conflate with `wasmJs` | Not implemented/verified |
| macOS Intel JVM/Native | No actual host/runtime, candidate (#44) | No actual proof |
| Linux x64/arm64 JVM | Actual P4/P5 [ordinary SDK](../spikes/linux-x64-jvm/README.md) FILE/LIVE/close on Ubuntu 24.04 native x64/ARM64 (glibc 2.39); #37 closed scoped development, unsigned artifacts | [x64 PulseAudio leaf](../spikes/linux-x64-audio/README.md) actual no-device consumer with private test libs; ARM64 audio, ALSA, system-installed host and physical capture unmeasured (#21) |
| Linux x64/arm64 Native | No actual host/runtime; #38 exact official Kotlin/Native LLVM21 Linux archive HTTP 404; #43 separate | No actual proof |
| Windows x64 JVM/Native | Actual x64 JVM [DLL/private package only](../spikes/windows-x64-jvm/README.md), production loader disabled; [JDK25 FFM system bootstrap/fixed NTFS](https://github.com/ic-timon/tinyasr-kmp/actions/runs/53110174949) but ancestor ACL rejected before DLL load. No recognition/non-admin/Native proof (#39/#44) | No actual proof (#21) |
| Windows ARM64 | Not configured as supported runtime; candidate only | No actual proof |

Tablet form factors use corresponding OS/CPU ABI; actual iPad/Android
tablet lifecycle, device availability and permission behavior are not
inferred from phone/simulator/runtime results.

## Cross-cutting release conditions

The owner-approved [fixed local Mac ARM64 v0.1 baseline](evidence/G6-01.md#owner-approved-v01-local-mac-baseline)
does not depend on hosted Mac CI success; actual hosted compile remains
blocked (#20). No cross-host attestation downgrade. For Android,
previous actual same-device JNI/reference recorded packet/result
agreement is not complete full V2 schedule proof; physical arm64 +
x86_64 runtime remain required (#19). Existing cross-host timing/text
differences are not passed parity. Per latest owner SDK-first decision,
small locked existing fixtures and SDK regression, not expanded model
quality corpus/thresholds, are the required focus.

Historical G0 stub/reference evidence remains in [original experiment](evidence/G0-03.md)
and [approved adapters](evidence/G0-03-adapters.md); it is not an ASR
evidence tier. Private local JAR/AAR/KLIB/static model artifact staging
is not public Maven/framework distribution. Release inventory and ordinary
consumption (#25/#41/#46), physical/privacy acceptance (#21/#23/#26/#31/#47/#48)
and remaining platform gates must be assessed independently. No public
version or stable supported-target declaration.
