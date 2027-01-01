# Engineering status

Last confirmed checkpoint: 2026-12-31, merged SDK probe
[8191538](https://github.com/ic-timon/tinyasr-kmp/commit/8191538cbb0993dd15ea55604480aa299f186b47)
and subsequent actual supplementary ARM64 emulator evidence.
This records actual incremental evidence, not a published SDK or a stable
support list. See the [platform matrix](platform-matrix.md).

## Accepted core work

- **G0/G1 closed.** Verified upstream C ABI10 and source/model pins,
  host-local toolchain and approved packaging adapters, licensed fixture
  inventory, [core task contract](api-contract.md), parser/reducer,
  transport, lifecycle and PCM boundary. Historical proof is in
  [G0-02](evidence/G0-02.md), [G0-03](evidence/G0-03-adapters.md),
  [G1-01](evidence/G1-01.md) and [G1-06](evidence/G1-06.md).
- **Mac public SDK.** Actual attested JVM native JAR and Native KLIB,
  real source-free [JVM](evidence/G2-07-public-jvm.md) and
  [Native](evidence/G2-07-public-native.md) consumers with FILE/LIVE,
  cancellation/reuse/close; Mac portion of #22 accepted, issue remains
  open for Android/full consumption.
- **G3 closed.** Actual [offline store](evidence/G3-01-model-store.md),
  [optional host-transport gzip/cache](evidence/G3-02-optional-download.md),
  [TinyLID](evidence/G3-03-public-lid.md), [Auto prefix replay](evidence/G3-04-auto-task.md),
  [context and optional TinyPar/EOU](evidence/G3-05-context.md),
  [limited SDK regression smoke](evidence/G3-06-sdk-smoke.md). Model
  provider/pack details remain provisional, not a new API freeze.

## Platform increments

- **Android:** actual attested dual-ABI [AAR](evidence/G2-05.md),
  independent ordinary [Kotlin APK/public adapter](evidence/Android-public-adapter.md),
  compile/package only. D8 Kotlin metadata rewrite warnings remain;
  minified/release behavior unverified. Earlier actual isolated ARM64
  16KiB emulator internal JNI/reference [proof](evidence/G2-06.md) compared
  recorded same-device non-null packets and final units and exercised
  lifecycle. Separately, the actual ordinary [public SDK ARM64 emulator
  probe](evidence/G2-07-android-arm64-sdk.md) passed FILE17/LIVE17 Auto
  exact, cancellation/reuse/close and verified model store. It does not
  replace physical/x86_64 or direct C/JNI chain gates.
  [Full strict V2 schedule](evidence/G2-06-strict-schedule.md) still needs
  real physical ARM64 and x86_64 emulator evidence (#19).
- **Apple:** actual iOS ARM64 device/simulator
  [core KLIB linking](evidence/G4-01-ios-public.md), then actual
  [standalone simulator execution](../spikes/g4-01-ios-simulator/README.md)
  and [standard UIKit host](../spikes/g4-02-ios-host/README.md) with
  ABI10 FILE17/LIVE17, Auto/reuse/close. The initial normal host failed;
  a later stage-labelled attempt passed, precise first cause unknown.
  #36/#42 closed for the measured SDK/private app scope. Physical device,
  public framework distribution and microphone remain unmeasured.
- **Web:** actual fresh pinned Rust Wasm source builds/browser ABI10
  but byte-identical cross-root output still fails
  ([#30 evidence](evidence/G5-01-wasm-fresh-source.md)). Owner-approved
  *non-release* pinned upstream prebuilt powers actual isolated Chromium
  [Worker](evidence/G5-02-worker.md), [cache](evidence/G5-03-model-store.md),
  [public Kotlin/Wasm Auto/multi-pack](../spikes/g5-04-web-auto/README.md)
  and [context/TinyPar](../spikes/g5-04-web-context/README.md). #30/#33/#35/#40/#45
  remain open formally; Safari/mobile, JS-IR and fresh artifact release not
  verified.
- **Linux JVM x64/ARM64:** [actual ordinary public SDK](../spikes/linux-x64-jvm/README.md)
  FILE/LIVE/close on standard Ubuntu 24.04 runners, unsigned separate
  ELF/JAR artifacts and measured glibc 2.39 floor. #37 closed for this
  narrow development gate; no older glibc, Native or distribution claim.
- **Linux Native:** #38 blocked; the official pinned Kotlin/Native 2.5
  LLVM 21 x86_64 Linux dev/essentials archive endpoints return HTTP 404.
  No compiled Linux Native runtime.
- **Windows JVM x64:** [actual DLL build and private package](../spikes/windows-x64-jvm/README.md),
  #136 package-only; production loader disabled. A separate JDK25 FFM
  prototype verified Windows system bootstrap and fixed NTFS volume but
  [failed the ancestor ACL gate](https://github.com/ic-timon/tinyasr-kmp/actions/runs/53110174949)
  before TinyASR DLL admission; elevated-hosted token, no inference or
  non-admin proof. #39/#43/#44 remain open.

## Optional models and audio

- Actual model packs are composable via `ModelSet.auto` and explicit
  shared capabilities, without weights in core. Private local
  [JVM](../model-packs/jvm/README.md),
  [Android](../model-packs/android/README.md),
  [Apple](../model-packs/apple/README.md) (explicit v2 layout; v1 retained),
  [Web](../model-packs/web/README.md) artifacts separate common VAD/LID and
  optional TinyPar. Real JVM/Mac Native/Chromium consumption; default
  Android v2 packs in actual ARM64 SDK probe, optional Android and new
  iOS pack variants compile/link/package only. #25/#41 remain open.
- G8 common contract/data plane (#13/#16) and actual
  [direct SDK audio integration](evidence/G8-public-audio.md) accepted.
  Mac ARM64 separate [authorized physical foreground validation apps](evidence/G8-03-macos-privacy-acceptance.md)
  recorded positive C/JVM/Native attempts; earlier first-permission and
  Native HostInactive observations remain, exact causes unproven. Public
  [JVM](evidence/G8-mac-jvm-factory.md) and
  [Native](evidence/G8-mac-native-factory.md) factories have no-device
  artifact/consumer proof, not full current physical privacy acceptance.
  [Linux x64/ARM64 PulseAudio](../spikes/linux-x64-audio/README.md) actual private
  packaged no-device public consumer and ABI1, with verified runner-only
  dependency extraction (normal system-installed host and hardware not
  measured). [Android](evidence/G8-android-audio.md) and
  [iOS](../spikes/g8-05-ios-audio/README.md) audio compile/link only;
  [Web](../spikes/g8-06-web-audio/README.md) actual typed Chromium
  recognition with fake media APIs, not real AudioContext/Worklet
  realtime hardware. #21/#23/#26/#31/#47/#48 remain open.

## Release and remaining gates

Current checkpoint: **v0.1.0-alpha.1 local core candidate generated and consumed**. Mac ARM64 JVM/Native initial scope; supplemental Android ARM64 emulator evaluation; iOS Simulator and Chromium development previews only. Audio and unverified platforms excluded from initial distribution scope. See [candidate scope and finite checklist](../ROADMAP.md#alpha1-候选范围与检查清单). No release/tag/publication approval, no original gate changes.

- Historical previously approved local coordinate
  `io.github.ic-timon:tinyasr-kmp:0.1.0-alpha.1` was actually generated
  by Kotlin Toolchain: root KMP metadata/GMM/POM, JVM JAR, macosArm64
  main and cinterop KLIBs, model-free/core-only. The
  [private Maven recipe and receipt](../spikes/alpha1-local-maven/README.md)
  record the exact 13 files and ABI10/archive provenance. Independent
  Gradle KMP and Kotlin Toolchain consumers passed actual FILE17/LIVE17
  ([#129](https://github.com/ic-timon/tinyasr-kmp/pull/129)). A copied
  private repository passed ordinary Native consumption with original
  producer access and network denied
  ([#130](https://github.com/ic-timon/tinyasr-kmp/pull/130)).
  Producer path metadata remains in the published-shape Native KLIB;
  release reproducibility, namespace ownership, distribution notices,
  source/docs artifacts, signing/staging and release authorization
  remain unverified. This coordinate is **not publicly available**.
  The #132 first package normalization used
  `io.github.ictimon.tinyasr` (optional audio/pack namespaces). The
  [new private candidate receipt](../spikes/alpha1-local-maven/normalized-local-receipt.json)
  was verified at the first migration; actual root
  consumers passed JVM/Native FILE17/LIVE17 after the rename. The exact
  #129/#130 and #132 receipts remain historical, not interchangeable.
  The maintainer now approved both Kotlin/Android and Maven group
  `top.aporia.tinyasr`, with local core coordinate
  `top.aporia.tinyasr:tinyasr-kmp:0.1.0-alpha.1`. They report Maven
  top.aporia registration; independent namespace ownership verification
  and release authorization still pending. New current
  [private artifact receipt](../spikes/alpha1-local-maven/aporia-local-receipt.json)
  records 13 actual artifact/metadata files; the ordinary root JVM/Native
  consumers passed FILE17/LIVE17 under the new coordinate, with six-target
  compile and dual ABI Android package evidence, no new device runs.
  See the [current private staging guide](../spikes/alpha1-local-maven/README.md).
- Owner-approved [v0.1 fixed local Mac ARM64 baseline](evidence/G6-01.md#owner-approved-v01-local-mac-baseline)
  has actual compile/artifact/inference evidence. Separate hosted Mac
  automatic compile-only CI remains blocked by native archive input-key
  admission/reproducibility; do not claim hosted CI pass or unlock other
  gates (#20).
- Android same-device C/JNI full strict V2 chain, lifecycle, physical
  ARM64 and x86_64 emulator still required (#19). Previously observed
  cross-host timing and Cantonese LIVE differences are not passed
  parity. Owner's latest [SDK-first acceptance direction](plan.md)
  (2026-12-31 14:30) uses a small existing locked fixture set, not
  expanded ASR corpus/quality thresholds as release prerequisites.
- #22 remaining ordinary developer sample target/public consumption, #25 release artifact
  inventory, #41 normal multi-platform public API/Maven consumption and
  #46 evidence/gate summary still open, plus platform/privacy gates.
  No published SDK version, public native artifact, release or date.

Live GitHub [issues](https://github.com/ic-timon/tinyasr-kmp/issues) and
[roadmap](../ROADMAP.md) remain the work tracker; update this file at
verified gate checkpoints.
