# G8-03 Mac arm64 Native foreground validation (partial #21)

This is the separate Native GUI slice after #74 JVM host. The prior owner
authorized one C-only physical test; that consent does not transfer to
either new JVM or Native identity. No new app launch, actual microphone
access, system permission query/request, device query, settings change,
raw audio, transcription, playback, upload, or distribution performed.
No physical P4/P5 or overall #21 closure claim.

## Actual static Native host

Dedicated source-local Amper macos/app projection using exact accepted
G8-01 common lifecycle, G8-02 native mono/rational 16 kHz data plane,
and actual MacCaptureBackend/cinterop. Existing pinned miniaudio
0.11.26 MIT-0 and private per-context no-device-write guard unchanged.
Input/source bytes verified in isolated scratch. The actual registered
Toolchain cinterop plugin builds the C bridge/driver/static library and
private AppKit shim. Actual capture_bridge, mac_capture and mac_miniaudio
object bytes identical to independently compiled C/JNI source objects.
No alternate build system, bundled JDK or Java/JNI runtime in Native app.

Kotlin Native main starts AppKit on main thread only via
tc_native_run_ui, registering a staticCFunction of the scoped diagnostic
task. Native/C worker callback occurs only after a user explicitly Starts
and the corrected permission/foreground gate allows admission; callback
does not enter Kotlin from realtime audio, only control worker.
The real Native host uses the same C permission/foreground policy:
unresolved OS prompt result only marks Ready, fresh foreground Start
required; already-granted active one click, no passive query, permission
reuse assumption, default auto-start, fallback or retry. Stop prior to
physical-start CAS is cancellation; after admission Stop drains.
C cached host latch (no OS query/no capture token) and explicit
permission observation/prepare/start CAS are separate functions. The
actual common terminal outcome gate rechecks the cached latch even
after native release, prior native sticky reason preserved. No hidden
hardware format/rate substitution or device-wide AudioObject writes.

A shared internal diagnostic task is now used by both Native and JVM
frontends (existing JVM result shape retained; no new public API or
normal artifact consumer). This is the already accepted common PCM
lifecycle, not a second ring/resampler. Task uses monotonic mark at
successful physical start return, five-second target with explicit
Stop/Cancel and foreground cancellation. Successful UI displays
native admitted input frames, canonical 16k mono frame count, input
rate/channel count, RMS and Released status only after Delivered,
actual release and verified canonical count; aborted results discard
aggregate and show typed terminal/release/no-resource/unestablished
status. Native task callback writes result into a bounded C message
buffer, never returns language pointer through boundary. Caller host
pins its UI gate until common task returns and cleanup settles.
No ASR/model, audio file, clipboard, network or playback. Transient
PCM memory only, not formal secure-memory proof. Existing upstream
driver may conceal gaps/synthesize silence or allocate inside its own
callback; only custom SPSC callback is bounded/no VM locks; upstream
driver/OS stop may block, no hard five-second shutdown proof.

## Actual safe evidence

Mac arm64 macOS 27.2.1 (26B131), Xcode 27.2 (27B52)/Apple clang21,
Kotlin Toolchain 0.15.0/Kotlin2.5.0, coroutines1.10.2, existing isolated
Temurin21.0.12+8 used for Toolchain only. Build commands in isolated
scratch, exact source pin verified prior to build:

    python3 spikes/g8-03/native-host-prepare.py "$work/native-project" "$work/upstream"
    (cd "$work/native-project" && ./kotlin build --build-dir="$work/native-build")
    python3 tinyasr-audio/desktop/build-native-foreground.py "$work/native-app" "$work/native-build"

Actual Mac arm64 static executable linked with system AppKit,
AVFoundation, CoreAudio, AudioToolbox, Foundation, CoreFoundation,
libobjc/libSystem/libc++ and Kotlin Native runtime system dependencies
(libresolv, libz, libncurses, libbz2, libcompression, libate, libbsm).
No libjvm/JDK, remote runtime or model/audio payload. Exact bundle
contents executable + Info.plist + local signature resources only.
Bundle identifier io.github.ictimon.tinyasr.native-foreground-validation,
specific microphone usage description, local ad-hoc signature verified
(no Developer ID, entitlements/settings or stable TCC identity guarantee).
Final signed executable SHA-256:

1f1caece549f111c8aab91ce3f6de3c6ef2d54b23095c72e72e17acb72a99aee

Separate **unbundled byte-identical executable copy** with explicit
--no-device-smoke enters CLI-only branch (never AppKit UI or permission/
device APIs). The actual C dispatch_async worker verifies distinct
pthread, calls a real Kotlin Native staticCFunction, tests real static
C ABI1 invalid-token status, then actual shared coroutine diagnostic task
using only synthetic C ring 480@48k→160@16k, exact native count/one
release. Worker callback result checked in C, external 30s bound.
Actual output PASS Native static invalid-token and synthetic task via
distinct C worker. Signed app itself **never launched**.

Separate normal Mac test projection via mac-prepare.py and actual
./kotlin build, safe scripts/test-project.py -p jvm -p macosArm64
with isolated caches, explicit verified scratch synthetic/real JNI
path+hash, PLAYWRIGHT_BROWSERS_PATH + PLAYWRIGHT_SKIP_BROWSER_GC=1,
no browser runtime. Actual **182/182** tests (JVM 89 audio +4 core;
Native 85 audio +4 core), zero failures/skips/aborts. Shared foreground
task cases actual injected synthetic ring 441@44.1k→160@16k with
native input count, typed Cancelled/PermissionRevoked/HostInactive
at both Prepare/Start admission, exact 0 valid starts and once-only
cleanup. Existing JVM-specific task, permission flow, cancellation
and guard regressions pass. Identical C gate normal/ASan/UBSan/TSan
rerun passed; exact C owner normal/ASan/UBSan and private guard helper
normal passed. Prior C app rebuilt byte-identically SHA
5ad847fd805afc4ffbfe46961d0653ba09c41de5f38f61cd1b2333cfb7d66838.
JVM compatibility app rebuilt with shared task, separate CLI real JNI
invalid-token smoke and ambient-option guard six probes passed; prior
reviewed JVM bundle is not overwritten. No global installs/caches,
browser, devices, permission or release.

## Future supervised owner action

Independent reviewer must verify exact head before any real opt-in.
Root asks user separately for this new Native identity; user manually
opens verified local TinyASRNativeForegroundValidation.app and clicks
Start. If OS requests permission, user chooses grant/deny themselves,
then explicitly returns to Ready and clicks Start again. Already
granted current identity and active user Start uses one action. Keep
foreground, optional Stop/Cancel, report only displayed aggregates or
failure/release; no raw content or settings changes. No TCC reset,
automatic grant, retries, or audio content collection beyond the
separately approved short physical validation. Real JVM and Native
physical metrics/driver release/indicator and separate denial,
revocation, interruptions/unplug and identity handling remain
unobserved. Windows/Linux/Intel/other architecture, independent
public consumers and release gates remain as planned. #21 OPEN.
