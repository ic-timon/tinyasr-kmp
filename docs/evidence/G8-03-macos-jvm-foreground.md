# G8-03 Mac arm64 JVM foreground validation harness (partial #21)

This is the JVM-first slice after #73; Native physical GUI integration
is a separate follow-on, not covered by this evidence. Root observed the
prior owner-authorized C-only physical result (see first-permission
evidence); that consent does not cover this fresh JVM process identity.
No new app launch, microphone/device access, permission query or request,
settings mutation, hardware capture or SDK release was performed.

## Actual host + real Kotlin task

The dedicated local-only AppKit bundle uses the same corrected native
Start/permission/foreground UI and private miniaudio guard as C proof.
Different bundle identifier io.github.ictimon.tinyasr.jvm-foreground-validation.
No passive startup permission query or device opening. The user must
click Start; already authorized and active can proceed in one click.
If unresolved, OS permission result merely marks Ready; fresh Start
required. No background capture, prompt automation, retry or fallback.

After user Start, the GCD worker initializes a JVM using JNI Invocation
API and actual local Temurin 21.0.12+8 libjvm via rpath. This precedes
all Kotlin capture admission: no microphone while JVM/classloading
prepares. The local JDK is required, not bundled or redistributed.
AppKit remains on main thread, no AWT event loop. RegisterNatives
binds four private host methods (cached latch, permission observation,
phase admission, stop flag). The Kotlin host calls actual pinned
MacJni through a gated MacCalls adapter. Before each native
prepare/start, the existing atomic host CAS admits only a still-active
explicit action, rechecks permission after a blocking result, and
fails closed on cancellation/focus loss. Stop before physical start
admission atomically cancels; once start is admitted, Stop drains.
No hard deadline or interruption guarantee for JVM/OS blocking calls.

The actual common G8-01 MicrophoneHost / MacCaptureBackend / G8-02
native mono and continuous 16 kHz resampler path runs inside the
embedded JVM, not C-only or a second ring. Capture timing uses monotonic
mark at successful native start return, five-second target, and
explicit Stop/Cancel. A worker polls host permission only within the
admitted attempt and stops querying after a sticky terminal state;
cached host atomic latch is also sampled by the existing terminal gate.
That cached JNI call is a host latch only, not an OS query, capture token
access, or device call. Actual release remains common coordinator-owned.
Only aggregate input format, 16 kHz frame count and RMS are shown
after Delivered and Released with nonzero frames. Cancel, denied,
focus/revoke or failures display terminal/release state, no aggregate.
No ASR/transcription, storage, upload, network or audio playback.
Worker scratch samples cleared after aggregation, immutable chunks/ring
may reside transiently in process memory; not secure-memory proof.
If native or JVM destruction blocks, UI can signal cancellation but
cannot promise timely physical release; no forced process kill.

This is a source-local test app, not a standalone public SDK consumer,
not a general packaged JVM runtime or TCC identity guarantee. Exact
local artifact tree trusted, local ad-hoc signature, no Developer ID,
entitlements or settings changes. Normal public consumer and distributed
runtime loader remain distinct gates.

## Reproducible safe test

Mac arm64 macOS 27.2.1 (26B131), Xcode27.2/27B52 Apple clang21,
Temurin21.0.12+8, Kotlin Toolchain0.15.0/Kotlin2.5.0, coroutines1.10.2.
Use existing isolated pinned toolchain and verified upstream as in
[G8-03](G8-03-macos-foreground.md).
Prepare fresh isolated projection with mac-prepare.py, explicit scratch
real/fake JNI path+hash, safe test-project.py and isolated Playwright
cache/GC disabled. Actual isolated Kotlin build and JVM/Native tests:

    python3 spikes/g8-03/mac-prepare.py "$work/project" "$work/upstream"
    (cd "$work/project" && ./kotlin build --build-dir="$work/build")
    (cd "$work/project" && python3 scripts/test-project.py -p jvm -p macosArm64 --build-dir="$work/build")
    python3 tinyasr-audio/desktop/build-jvm-foreground.py "$work/jvm-app" "$work/build" "$work/native-build" "$isolated_m2_cache"

The last script copies exact local audio/core jars and pinned stdlib,
coroutines, annotations from isolated local cache, actual real JNI with
digest receipt, links arm64 AppKit host against local libjvm, and builds
separate CLI smoke executable with Foundation only (no AppKit/AVFoundation).
Actual CLI invokes JNI_CreateJavaVM, RegisterNatives, Kotlin static smoke,
real digest-verified JNI library ABI1/invalid-token status, then destroys
VM; output PASS JVM embedded actual native invalid-token smoke.
No capture path or OS device permission call invoked. Bundle itself
not launched. Actual source-level JVM task synthetic tests use actual
native fake ring 480 frames at 48k, same task returns only 160 canonical
16k frames, exact input format and Released; denied signal zero opens.
Fresh actual JVM+Native combined tests **177/177** (JVM 86 audio+4 core,
Native 83 audio+4 core), zero fail/skip. Native tests do not establish
physical Native GUI proof. C prior AppKit app rebuilt byte-identical;
C gate normal/ASan+UBSan/TSan, new pre-start Stop cancellation vs
admitted Start drain gate passed. Actual pinned miniaudio guard and
inert owner checks passed. No real OS device call.

Final local signed app executable SHA-256:
00885a2a2df393b9481e9502cd2f0b6e9674a796f0fbc93309ce5f8a24cb2f6d
Local actual audio-jvm.jar SHA-256:
ec87ed5db210af6ddfda6882234c97d91010ef0801443b724c349db5c6f134b8
Local actual core-contract-jvm.jar SHA-256:
11f3ce8007dc35930df489d74465298c9901c95ef636be373701d5b31a35dee9
Real JNI unchanged:
5b69c9d2b779a998ee7d0c0a07a470fcaef91bf231c8145f170c8012bd4d58cb
All arm64, local Info.plist and signature verified. No binaries committed.
No JDK installation, runtime publishing or shared cache alteration.

## Separate owner action after independent review

Root must obtain explicit separate authorization. User manually opens exact
verified local TinyASRJvmForegroundValidation.app and clicks Start;
if new identity asks permission, user chooses OS prompt, returns to Ready,
then manually clicks Start. Already granted on this identity takes one
Start. Keep app foreground. Wait ~5 seconds or Stop/Cancel. Report only
displayed aggregate/release or failure code; no raw audio. Do not reset TCC
or assume earlier C identity grant applies. Embedded VM launch/GUI prompts,
actual OS identity, real capture and user-visible release are not verified
by the CLI smoke. Separately planned Native AppKit integration and actual
physical test, denial/revoke/interruption/unplug and independent artifact
consumers, other desktop OS/arch remain required. #21 remains open.

## Independent HOLD correction

[Reviewer HOLD](https://github.com/ic-timon/tinyasr-kmp/pull/74#issuecomment-8229354484)
demonstrated benign ambient VM properties could be ingested by JNI Invocation
from JAVA_TOOL_OPTIONS and _JAVA_OPTIONS (JDK_JAVA_OPTIONS ignored in
the examined invocation). This host now rejects **presence**, including
empty value, of all three variables before permission action and again
before JNI_CreateJavaVM. No printing values, no environment removal or
settings change; use an explicitly clean launching environment. Actual
separate CLI smoke clean path PASS; six harmless -D/empty probes
independently rejected with fixed text/exit 1 and no stderr or VM creation.
No executable injection options/agents tested. Build verifies exact local
Temurin 21.0.12+8 release metadata and logs libjvm SHA-256
0e3dc9a33266678c4befcb015939a12b468faba0ca3f79fbfc80c288375a3155.
Runtime dladdr(JNI_CreateJavaVM) and canonical realpath must match the
pinned linked local libjvm path before invocation. This is a trusted local
host preflight, not protection from pre-main loader/DYLD injection,
a compromised JDK, same-user artifact tampering or environment mutation
by untrusted in-process code; no arbitrary environment enumeration,
global edits or security sandbox claims. JDK remains unbundled.

Reviewer also reproduced explicit host abort at native Prepare or Start
gate before observer reacted, erroneously shown as BackendFailure.
ABORTED gate now throws CancellationException before native admission,
preserving explicit cancellation. Task terminal Cancelled if no
microphone scope yet assigned, separately tracks native preparation
receipt: no resource acquired when never called, Released only when
acquired token closed with OK, Failed on close failure, and not
established when acquisition/release uncertain. Assigned microphone
continues to use its actual common lifecycle state. Deterministic
actual JVM task regression holds observer at OK, rejects phase 4
(zero opens/closes/starts; Cancelled/no resource) or phase 8 (one
prepare, zero actual starts, one late close; Cancelled/Released).
No fabricated release receipt. Fresh actual JVM/Native tests
**178/178** (91 JVM, 87 Native), zero failures/skips/aborts. Exact
unchanged C host gate re-executed normal/ASan+UBSan/TSan all PASS.

Corrected AppKit bundle compiled, plist/signature verified, actual
embedded no-device CLI smoke and six ambient probes re-executed.
All preceding preview apps superseded; do not launch them.
New executable SHA-256
c1ce9f13c269c1dd53b1cecbd6e424565e117f9cd5f8347533f404010ad108fa
and audio-jvm.jar SHA-256
1186b3e3af444b321c51f71bd1b32ec4c01623c861f720c04c930921de849c55.
Real JNI unchanged SHA-256
5b69c9d2b779a998ee7d0c0a07a470fcaef91bf231c8145f170c8012bd4d58cb.
No new app launch, permission query, mic/device access, settings,
private audio, publication or JDK installation.
