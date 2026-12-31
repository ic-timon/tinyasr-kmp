# G8-01 · Optional audio capture contract (accepted core)

**Core principles accepted by Timon on 2026-12-30 at 22:29 (UTC+08), after independent review.** This is an isolated compileable Kotlin proposal and fake-only lifecycle proof, not a production SDK or platform-support declaration; no actual microphone access,
OS permission request, source converter, recording sink or production module is added.
The accepted core contract in [api-contract.md](api-contract.md) remains unchanged.
This records the G8-01 approval; G8-02 now adds an actual staged common
[data plane and explicit sink](../tinyasr-audio/README.md), still without a
physical platform port or published API change.

## Dependency and calling shape

Future `tinyasr-audio` depends on the core PCM contract, never the reverse. A plain
server, prerecorded PCM, another recorder, or user-owned media pipeline can use
core without microphone APIs, native capture dependencies, manifest permissions,
or any device. Audio on its own provides `AudioInput` and may be consumed without
ASR. Neither module initiates capture when a model is loaded or when constructed.

The proposed audio contract, currently under the experimental
`io.github.ictimon.tinyasr.audio.proposal` namespace, keeps the accepted task-first shape:

```kotlin
// Open/prewarm ASR in the host's existing lifetime before the recording click.
// Invoked by the host's explicit user action, NOT on app startup.
micHost.withAuthorization { grant ->
    when (grant) {
        is AuthorizationResult.Rejected -> showUnavailable(grant)
        is AuthorizationResult.Ready -> withMicrophone(grant.config) { mic ->
            readyAsr.recognize(mic, Language.auto()).collect { render(it.text) }
        }
    }
}
```

For the usual action, `micHost.withMicrophone { mic -> ... }` is proposed as
a convenience over the identical scoped mechanism; rejected authorization throws
a typed CaptureException. The advanced path above retains the actual rejection
observation for UI. Prepare/load/prewarm ASR before requesting user capture so
a microphone is not running while a model loads unnecessarily.

A sibling UI/control coroutine calls `mic.stop()`; Cancel cancels the owning
task. The complete separately compiled examples in
[Usage.kt](../spikes/g8-01/consumer/src/Usage.kt) show this structured ownership
and record-only PCM consumption. A separate [server consumer](../spikes/g8-01/core-only/src/ServerUsage.kt)
compiles without the optional audio module. The core declaration is copied
byte-for-byte from the accepted G1-02 spike; its recognition methods are
deliberately nonfunctional placeholders. None of these examples silently
starts a recorder or writes a recording.

### Authorization, not a universal permission switch

A platform-specific factory creates a `MicrophoneHost` bound to the host
Activity/scene/window/session/frame and platform capabilities. The concrete
factory signatures and platform type substitutions are proposed, not implemented.
`capabilities` and `inspect()` describe observations, never prompt, enumerate
devices, activate a device or infer a durable grant.

| Dimension | Candidate |
| --- | --- |
| Backend support | Available, Unsupported, Unknown (availability of an adapter, not a usable microphone) |
| Authorization path | HostPermission, ExplicitOpenAttempt, PrepareStream |
| Permission observation | Granted, NotDetermined, Denied, Restricted, Unknown, NotApplicable |
| Device observation | Unknown, Available, Unavailable |
| Host request hint | nullable Boolean, only where the specific host knows; never a global can-reprompt guarantee |
| Operation result | Ready (one scoped attempt), or Rejected with typed reason and observation |

The host owns rationale, permission request, settings navigation, app/scene
lifecycle, display of denied/restricted states and any retry decision. The
library never quietly re-requests, switches devices, resumes after interruption,
launches settings, creates background services, manipulates system privacy
controls or retries a failed capture. Unknown is not Granted; a platform with
no portable permission query may support an explicit open attempt and return an
observable runtime failure. Restricted is used only when the platform can
distinguish a restriction; denial alone does not imply permanent restriction.

`withAuthorization` is an explicit foreground user-start action. It invokes
the injected host's `prepare` once in caller context (no hidden dispatcher hop).
A Ready token is opaque, single attempt, bound to its authorization coroutine
scope and host/backend. The caller must be an actual structured Job descendant
of that scope; copying coroutine context to a detached Job does not confer access.
Unused tokens expire with that scope, including on
cancellation. `withMicrophone(config)` consumes the token, rechecks current
authorization/host activity, opens the session without prompting again, and
closes resources even when acquisition/caller cancellation races. It cannot
be stashed for subsequent recordings. Each new recording requires another
explicit user action. The first release candidate is foreground-only, default
route, with no sink and no auto-restart. Every potentially prompting open or activation operation belongs inside explicit,
cancellable prepare, including Web getUserMedia/AudioContext resume and applicable
Windows device access. A prepare may already own active resources while the
user-authorized attempt is pending, never during passive inspection.
The backend must dispose of late acquisitions after cancellation, revocation or
expiry; only a proven short nonprompt start/transfer is shielded.

The internal adapter has four responsibilities:

1. capability/inspect (no sensitive acquisition);
2. caller-context prepare (may request using host delegate, or open a prepared
   stream/device where access may itself prompt); it owns pending resources until transfer, including cleanup of
   late callbacks after cancellation;
3. short bounded, proven nonprompt start/abandon of the attempt; start rechecks permission and
   host validity, failure cleans partially acquired resources; success transfers
   an owned session;
4. session emits serialized PCM and a sticky first fault, stops its producer
   without waiting on downstream, and closes/aborts exactly once. Release is
   bounded, wakes blocked readers and never requires collector progress.

Actual platform implementations must enforce these obligations, not rely on
fake cancellation timing or treat a dead native callback as a successful stop.
No guarantee is made that an arbitrary malicious backend or native driver
obeys this contract. Permission error subtyping and platform factories remain
provisional pending platform implementation and actual OS evidence.

## Lifecycle, data boundary, privacy

Capture state (provisional): `Recording → Draining → Closed(Delivered(frames))`
or `Recording/Draining → Closed(Aborted(reason))`. Preparing is outside the
capture state machine, returned as authorization result. There is one
collector per capture attempt, no replay. The host observes a
`StateFlow<CaptureState>`; this is capture/PCM outcome, **not** an ASR
recognition success signal. Capture phase is not a permission status. `Closed` means logical admission
closed; `CaptureRelease` separately reports NotStarted/Releasing/Released/Failed.
Do not equate an early Closed(Aborted) state with settled cleanup, or infer an
OS privacy indicator is off (other host streams may exist). A failed release
is retained and surfaced, not silently retried. Shared cleanup failures are
attached at most once per identical reference to a primary exception in the
coordinator; coroutine stacktrace recovery may wrap exceptions or drop
suppressed diagnostics across boundaries. The release state and memoized
failure on repeated close are observable; identical diagnostic transport is
not guaranteed across JVM and Native.

- Stop: halt production, release producer as required, then deliver bounded
  tail in order and close the PCM stream normally. Stop returns without waiting
  for the collector, including calls made by that collector. EOF is a success
  only during draining, after actual release. Terminal delivery commits after release
  settlement, rechecking sticky fault and active owning/collector Jobs; explicit
  abort or cancellation/revocation observed before commit wins, with the first
  recorded abort retained. If an owning or collector Job is subsequently canceled
  before that release settles, the capture state retains its first recorded
  abort reason but the canceled coroutine observes its CancellationException,
  not a synthesized CaptureException. A genuine downstream or caller
  exception remains primary, even if it is a publicly constructed
  CaptureException with the same type/fault as a device failure. The capture
  records ConsumerFailed for that caller-origin exception, not the caller's
  fault code (unless cancellation itself was the originating failure).
  Private per-capture provenance and the actual emit failure identify
  coordinator-generated outcomes rather than a public type test; no wrapper
  replaces the downstream throwable. This distinction prevents a user's cancelled recording from failing
  unrelated siblings in an ordinary structured scope. The state gate is never
  held while releasing or awaiting
  stop settlement. The recognizer may subsequently
  finish its own tail or fail independently.
- Cancel/close, revoke, lost device, host inactive, interruption, privacy mute,
  overrun or backend error: abort, release, wake pending input and report typed
  outcome; no new chunk admission after failure. One already admitted chunk
  may be in flight. No normal EOF/ASR-success inference from an aborted source;
  no resume automatically. Cancellation stays cancellation and downstream
  exceptions remain the caller's exceptions.
- Repeated stop/close do not repeat underlying stop/release (a failed release
  remains observable to repeated close); a duplicate collector is rejected without
  stopping its predecessor. Scope exit without successful collection/drain
  is an abort, not a zero-frame successful recording. Release has one attempt;
  a release failure cannot mark normal EOF successful. Actual adapters must
  implement bounded settlement; the fake is not a proof of native cleanup.
- PCM follows the accepted core: owned immutable copied finite Float32,
  normalized [-1,1], 16 kHz mono, contiguous Long frame index from zero, no
  gaps/duplicate indices. The hardware sample rate/channel count are not the
  output contract. Conversion, overflow policy, preallocated bounded queues,
  native callback scheduling, timestamp mapping and optional WAV sink belong
  to G8-02. Overrun must fail explicitly, never fabricate gap-free silence or
  silently discard frames. Producer retention and downstream queue budget
  must be bounded independently of session duration.
- By default, no source WAV, raw audio logs, telemetry upload or recording
  retention. A future explicit host-selected sink must expose its own outcome
  and partial-file policy (G8-02). No automatic permission declaration in
  core. No permission changes or real microphone activity in this proposal.

## Concrete host integration map (conceptual, not compiled OS adapters)

These delegate names are illustrative TODOs for each platform issue. Each
must create the same common `MicrophoneHost`, using its real OS semantics.
Only the common caller above and the sibling controls example compile now.
Tablets are Android/iPadOS respectively; Windows/Linux/macOS tablet/desktop
form factors use their OS and packaging-specific backend, not a made-up tablet
ABI. Web includes mobile browsers. Backend capability must be independently
proven for each target/architecture at its later gates.

| Host | Passive observation & authoritative action | Host requirements and failure handling |
| --- | --- | --- |
| Android phone/tablet, Activity/Compose | `AndroidMicrophoneHost(activity, runtimePermissionLauncher, foregroundState)`: host queries `checkSelfPermission(RECORD_AUDIO)`; user action host launcher handles rationale/request, then adapter starts AudioRecord only after current foreground/grant check. | Host manifest RECORD_AUDIO and runtime permission API23+. shouldShowRequestPermissionRationale false is not universal permanent-denial status (also first request). Runtime revoke, one-time permission, mic privacy toggle, lifecycle loss, busy/disconnect/silenced or AudioRecord read errors are explicit aborts where observable. Foreground-only default; no FGS or notification/storage permissions added. If host later needs microphone FGS, target34 service type microphone and FOREGROUND_SERVICE_MICROPHONE permissions plus while-in-use restrictions; Android target31+ FGS background start restrictions and target34 permission enforcement are host-owned separate design, not config switch. |
| iOS/iPadOS | `AppleMobileMicrophoneHost(scene, permissionDelegate, audioSessionLease)`: AVAudioApplication permission API on iOS17+, AVAudioSession legacy path; explicit user request by host, AVAudioEngine tap only after authorization and session lease. | NSMicrophoneUsageDescription in host Info.plist; missing usage declaration is configuration error to detect before the OS request where possible. Scene foreground, actual route/session category/mode/activation chosen by host; release only session resources owned by capture; do not deactivate another host activity's shared AVAudioSession. Observe permission revocation, interruption/route loss; no automatic resume after call/device change. |
| macOS JVM or Native desktop/tablet-like host | `MacMicrophoneHost(hostIdentity, permissionDelegate, foregroundState)`: AVCaptureDevice audio authorization status and host-bound request; actual backend CoreAudio/miniaudio later. | TCC attributed to actual signed/bundled/executing host, not a standalone JVM/native library grant. Usage description where required; App Sandbox microphone `com.apple.security.device.microphone` differs from Hardened Runtime audio input `com.apple.security.device.audio-input` where applicable. Signing/entitlements are host responsibility. A terminal test or JVM permission result cannot certify a signed app. Denial/restriction, unavailable input, route loss abort; do not edit TCC. |
| Windows desktop/tablet | `WindowsMicrophoneHost(window, privacyDelegate, foregroundState)`: where no portable status query applies, Unknown + explicit authorized WASAPI access; use PrepareStream for policy/host paths where resource access can prompt, ExplicitOpenAttempt only if demonstrably nonprompt; packaged capabilities where required. | App model matters: packaged/AppContainer microphone capability versus unpackaged Win32 desktop privacy and organization policies (including newer Windows11 controls). Windows 11 24H2+ managed unpackaged Win32 controls can show a consent prompt on resource access; that access must run in cancellable prepare, never shielded start. No universal request dialog or permission flag. Report observable access-denied/policy only if distinguishable; device busy/absent/service unavailable independent. Do not enable system privacy/registry/group policy. |
| Linux desktop/tablet | `LinuxMicrophoneHost(window, audioSessionDelegate, foregroundState)`: Unknown or NotApplicable only if genuinely supported by context; explicit session/open through PipeWire/PulseAudio/ALSA/miniaudio backend. | Session manager, permissions, Flatpak/container policy, service, device access are host/environment-specific. Flatpak exposes PulseAudio socket permissions; portals depend on actual application/session and no generic XDG microphone permission portal is assumed. Do not change groups, sudo/chmod/devices or sandbox permissions. Distinguish access denial from no audio server/device; no universal prompt. |
| Web phone/tablet/desktop | `WebMicrophoneHost(document, userActionDelegate, contextLease)`: secure context + policy check; user click invokes getUserMedia (prepare may acquire tracks), AudioContext resume if required by browser gesture policy (all potentially prompting work in prepare); transfer prepared stream only to scoped capture. | HTTPS/secure context and iframe Permissions Policy/delegation; permission query unsupported varies, Unknown is valid. User action required by SDK policy (not a blanket spec claim every getUserMedia needs activation). Prompt may never settle; cancellation must not block on browser promise, late success stops every owned track. Observe track ended/mute, visibility/navigation, context failure; release owned tracks/worklet/context without closing borrowed context; no automatic restart. Browser supports input independently of WASM ASR; no SharedArrayBuffer assumption. |

For example, the Android host binds its actual Activity Result launcher;
iOS passes the owning scene and its AVAudioSession lease; desktop binds the
window/executable/privacy policy instead of inventing a mobile grant;
Web calls the factory's explicit action from the actual click callback, not
after a background scheduling hop. Each then uses the **same** scoped Kotlin
caller; no host types appear in the common interface. Host delegates must map
OS errors and enforce one-shot callback completion/cleanup, including stale
Activity/scene/track tokens. Implementation and physical tests are later gates.

Primary platform references (policy details should be rechecked at implementation):
- Android [request permissions](https://developer.android.com/training/permissions/requesting),
  [FGS types](https://developer.android.com/develop/background-work/services/fgs/service-types),
  [background start restrictions](https://developer.android.com/develop/background-work/services/fgs/restrictions-bg-start).
- Apple [AVAudioApplication](https://developer.apple.com/documentation/avfaudio/avaudioapplication),
  [usage description](https://developer.apple.com/documentation/bundleresources/information-property-list/nsmicrophoneusagedescription),
  [AVAudioSession](https://developer.apple.com/documentation/avfaudio/avaudiosession),
  [sandbox microphone entitlement](https://developer.apple.com/documentation/bundleresources/entitlements/com.apple.security.device.microphone),
  [hardened-runtime audio input entitlement](https://developer.apple.com/documentation/bundleresources/entitlements/com.apple.security.device.audio-input).
- Microsoft [app capability declarations](https://learn.microsoft.com/en-us/windows/apps/package-and-deploy/app-capability-declarations),
  [desktop app privacy access](https://learn.microsoft.com/en-us/windows/client-management/manage-desktop-app-privacy-access),
  [enable device capabilities](https://learn.microsoft.com/en-us/windows/apps/develop/devices-sensors/enable-device-capabilities).
- [Flatpak sandbox permissions](https://docs.flatpak.org/en/latest/sandbox-permissions.html),
  [XDG Desktop Portal APIs](https://flatpak.github.io/xdg-desktop-portal/docs/).
- W3C [Media Capture and Streams](https://www.w3.org/TR/mediacapture-streams/),
  [Web Audio](https://www.w3.org/TR/webaudio/).

## Accepted owner decisions

1. **Optional, one-way module**: keep core pure PCM and expose audio
   separately, with identical task-first call shape and independent use.
2. **Scoped host authorization**: explicit action with
   `withAuthorization` + `withMicrophone`, opaque one-attempt token, real
   platform-specific host delegates; any potentially prompting backend may prepare
   live resources during action (not solely Web).
   Alternative unscoped cached grant makes stale permissions/resource leaks
   harder to prevent.
3. **Orthogonal observations and typed failure**: do not expose
   a universal permission Boolean or automatic retry; keep concrete factory and
   detailed platform error mappings provisional until tested.
4. **Foreground-only, explicit stop/drain vs abort**: no automatic
   restart/route changes/background capture; structured cancellation and
   exactly-once release attempt; real data plane and device behavior later.
5. **No recording storage by default**: default route, bounded
   PCM conversion/buffering, explicit overrun failure; optional explicit sink
   and advanced route/configuration belong in G8-02 and later host gates.

Timon explicitly approved all five recommended core decisions in the owner review at 22:29 (UTC+08), 2026-12-30. Concrete platform factories, detailed error mappings, conversion/buffer and timing parameters, optional sink/partial-file policy and advanced routing remain provisional pending real evidence. Approval of these design principles is not approval to record any audio,
request real permissions, alter app signing/entitlements, or ship a platform.
See [G8-01 evidence](evidence/G8-01.md) and subsequent G8-02–08 gate criteria.
