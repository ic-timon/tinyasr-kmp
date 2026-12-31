# Optional iOS/iPadOS microphone adapter (compile/link only, Related #47)

The optional `tinyasr-audio` module now registers iOS device ARM64 and
Simulator ARM64 and uses the existing scoped OwnedAudioInput/PCM
contract. No audio dependency for core-only consumers. **No capture,
permission query/request, device observation/enumeration or simulator
execution was done for this proof.** Physical #47 stays open.

## Host authorization is not session configuration

Use a new one-attempt `IosMicrophoneAccess` for each intentional
foreground recording. The app owns `NSMicrophoneUsageDescription`,
permission rationale/request/observation and AVAudioSession
category, mode, activation and restoration. The SDK does not query
permission or set/change/deactivate the host's shared AVAudioSession.
Observation `sessionReady(true)` means the host has already made
its recording session ready, not a request to activate it.

The installed iOS SDK27.2 headers declare AVAudioApplication
recordPermission and requestRecordPermissionWithCompletionHandler
starting at iOS17; prior system APIs are AVAudioSession
recordPermission/requestRecordPermission. They are **host-only**.
Marshal actual permission result to the serialized host action. If
undetermined, the host may explicitly request first; supply the final
grant/deny result. Do not interpret the permission dialog returning
as an automatic new Start. After first grant, show Ready and require a
fresh explicit Start; a genuinely inactive foreground still rejects.
A host with an existing grant can observe it during the explicit
action without an unnecessary additional permission dialog.

```kotlin
val access = IosMicrophoneAccess()
val host = createIosMicrophoneHost(access) // inert, no OS audio calls
access.foreground(true) // observed by host lifecycle
access.beginPermissionCheck()
// host observes/requests permission itself, then forwards actual result:
access.permissionResult(PermissionObservation.Granted)
// host has configured and activated its own AVAudioSession:
access.sessionReady(true)

// Separate explicit user Start action, not an automatic permission callback:
if (access.explicitStart()) {
    host.withMicrophone { mic ->
        asr.recognize(mic).collect { update -> /* render */ }
    }
}
```

During an attempt the host forwards system observations:
`foreground(false)` (background/loss), `interrupted()` (start of
AVAudioSession interruption, including calls), `routeChanged()`
(route notification, e.g. unplug/plug), `revoke()` (verified permission
loss), `sessionReady(false)` (host activation/configuration ceased),
`privacyMuted()` (actual observed mute, not inferred from zeros; iOS17
AVAudioApplication exposes input mute observation). These latch a
terminal rejection/abort, no automatic resume, permission re-request,
route retry, background recording or session takeover. The host owns
notification registration, observation and session restoration after
capture release. New attempts require a new access object and fresh user action.

## Bounded tap adapter

Only after admitted prepare, own a new AVAudioEngine and input-node tap.
No output/playback node is added. Use actual observed 16k/44.1k/48k
noninterleaved Float32, one through eight channels; zero input channels
are unavailable, other formats explicitly Unsupported (no hidden
converter or rate/route fallback). SDK header defines supported tap
request range 100–400ms; ask for 100ms and bound actual callback to
400ms at observed rate (19200 frames maximum at 48k), capacity
32768 mono native frames, one preallocated interleaved scratch and ring.
The common ring defaults remain 4096 for other adapters; only this
tap opts into the bounded larger whole-block offer. Existing
downmix/resampling/PCM checks and continuous stream semantics apply.

A tap borrows the AVAudioPCMBuffer only for the callback; copies
planar data into owned preallocated scratch and one atomic ring offer,
no lock/suspension/Flow/log/user callback. Valid contiguous
AVAudioTime sample timestamp required; reject discontinuity, actual
format change, invalid PCM, concurrent callback or overrun. No silent
drop/zero padding as speech and no inferred privacy mute. No hard
real-time guarantee for ObjC/Kotlin bridging/OS callback scheduling.
Install tap with nil format (actual format, no SDK reformat). iOS27+
uses the SDK's new error-return installTap overload guarded by runtime
OS version, earlier baseline uses legacy method; OS exception/device
behavior still needs physical verification.

Structured worker owns engine open/start/stop/removeTap. Admission
rechecked before engine allocation, input-node acquisition, format
observation, tap installation, and engine start. The installed tap is
marked owned before the next admission, so a terminal host change
between tap and engine start prevents engine admission and removes the
owned tap during cleanup. Already
admitted blocking native call can only settle on return. Normal stop
ends callback admission, physically stops and removes this owned tap,
allows already-admitted bounded copy to finish, then seals the ring
for final drain. Abort discards pending data; sticky fault survives
cleanup. Stop/removal attempted independently; if admitted callback
does not settle within one second after teardown, fail rather than
claim Delivered. No guarantee OS stop itself returns within a deadline;
host's shared session is never explicitly changed by adapter. Physical
privacy indicators, route changes, engine behaviors and callback
allocation/timing remain unproven.

## Build/link proof

Using existing pinned isolated cache, current SDK iOS device and sim
target links, native preparation and Rust1.98.0 as in
[core iOS evidence](../../docs/evidence/G4-01-ios-public.md):

```sh
python3 native-build/build.py prepare --source "$PINNED_SOURCE"
./kotlin --shared-cache-dir="$ISOLATED_KOTLIN_CACHE" \
  build -m tinyasr-audio -p iosArm64 -p iosSimulatorArm64 \
  --build-dir="$PRIVATE_BUILD"
python3 spikes/g8-05-ios-audio/link.py --build "$PRIVATE_BUILD" \
  --cache "$ISOLATED_KOTLIN_CACHE" --konanc "$PINNED_KONANC" \
  --output "$NEW_PRIVATE_OUTPUT"
```

All wrapper invocations use explicit private bootstrap/cache/JDK/home,
network denied. The ordinary independent [Usage.kt](Usage.kt) imports
public core/audio APIs only, includes fresh armed recognition function
and a compile-only denied/unarmed no-device gate example. Both target
test KLIBs/executables compile/link, but **never execute them on iOS or
Simulator for this proof**. Link validates actual per-target core
interop/archives and audio KLIB platform/API dependencies; audio KLIB
contains no additional native payload. Prior actual core runtime
#36/#42 is not audio hardware verification.

Actual safe host JVM audio tests use existing
`scripts/test-project.py -m tinyasr-audio -p jvm` in isolated scratch,
including the model-free iOS tap ingress known samples, normal admitted
tail, 4800/19200 full offers, gap/invalid timestamp/concurrency/abort.
The Apple-specific first-grant/host session-ready/interruption fake
gate test and deterministic revocation between tap installation and
engine-start admission (zero engine starts; one stop/close) are
compiled/link-only (not executed on a simulator).

Actual host macOS ARM64 27.2.1 (26B131), Xcode27.2 (27B52),
iPhoneOS/iPhoneSimulator SDK27.2, Kotlin Toolchain0.15/Kotlin2.5.0;
actual final both target audio/core and test KLIB compile/link PASS,
ordinary public executable link PASS (never run):

| Target | Audio KLIB bytes / SHA256 | Consumer bytes / SHA256 | Platform |
|---|---|---|---|
| iosArm64 | 196548 / `ba64e5739f9c0242703fcdd6c5cdbb719acd5b2b334631b51bca32e996fdec1f` | 3022000 / `dac79223415d047a510a10b2a0de6d522ae2f911549145d68c0bf2fc85f19075` | 2 |
| iosSimulatorArm64 | 196614 / `2d23c90cba131ce817022bfd05a9ab84fa2cf35260d73b142f4efe305283596e` | 2996056 / `a8aa243ca5f459ddda8137890648a2ae37f51ca53338ed0592724b8171c96e37` | 7 |

Both ARM64 Mach-O min iOS15 deployment, not a minimum device-support
promise. Actual current core KLIBs 395494B SHA
`b97c86e567fa4abc8d295713b0225bbf029a17683e87a69fab6ce4ff83ab1e77`
(device) and 395567B SHA
`3661a45e6c172739df3e3dd931499576097422ee25a8716fdc7e736501fb6e7d`
(simulator); existing distinct attested iOS C archives
acc43a95… (device) and c59a416a… (simulator) verified via staged
cinterop. Before the Apple-only admission correction, actual safe JVM
audio suite **63/63** passed including the
three iOS ingress synthetic tests; no real permission, model inference,
device or microphone test in this audio slice. No new downloads,
third-party dependencies, publication or default browser cache.
