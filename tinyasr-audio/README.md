# Optional tinyasr-audio module

This is the optional, one-way `tinyasr-audio → tinyasr-kmp` production
Kotlin module for JVM, macOS ARM64, Android, iOS/iPadOS (compile-only), and wasmJs (synthetic media only), compiled against the actual SDK.
The owner-approved [G8-01 contract](../docs/audio-contract-proposal.md)
scopes authorization, capture and stop/drain independently of inference.
The core has no reverse audio dependency. The macOS ARM64 JVM
and Native candidates share the provisional public Mac host factory and
authorization latch. JVM has opt-in local JAR packaging; Native hardware
is an explicitly opted-in local KLIB producer. The normal Native
data-plane build (without miniaudio) reports Unsupported at the factory.
Android has a production API23 AudioRecord adapter and a compile-only
local AAR/APK sample; actual Android device acceptance remains pending.
The iOS/iPadOS AVAudioEngine host-ready adapter is independently
[compiled/linked only](../spikes/g8-05-ios-audio/README.md); physical privacy,
route and recording checks remain pending. Web has an opt-in host-owned
[AudioWorklet adapter](../spikes/g8-06-web-audio/README.md) with a real
source-free Kotlin/Wasm synthetic-media proof; actual browser microphone
and privacy acceptance remain pending. Additional platforms remain separate. Import/build never queries
permissions or opens devices.

## macOS ARM64 JVM / Native: host-owned foreground action

Create one `MacMicrophoneAccess` per explicit attempt and supply it to
`createMacMicrophoneHost(access)`. The host app owns its signed identity,
microphone usage description/entitlements, actual OS permission request,
and foreground/focus events. SDK methods only consume caller-supplied
observations, never query or change TCC/system privacy settings.

```kotlin
val access = MacMicrophoneAccess()
val micHost = createMacMicrophoneHost(access)
// In host UI events:
access.foreground(true)
check(access.beginPermissionCheck())
// Host checks/requests permission independently; callback supplies the result:
access.permissionResult(observedPermission)
// A separate foreground Start after the grant, or the original explicit
// action when permission was already granted:
check(access.explicitStart())
```

Wire actual focus loss to `access.foreground(false)`, revocation to
`access.revoke()`, and user cancel to `access.cancel()` plus cancellation
of the owning coroutine. A first permission dialog may deactivate the
window; its grant does not start recording. An armed/consumed attempt is
terminal after focus loss/revoke/cancel, even if focus/grant later returns.
No automatic retry or resume. The factory is inert until a valid
explicit action consumes the authorization; a potentially blocking
driver call admitted before cancellation must settle on return.

In the explicitly armed action, use the same scoped recognizer:

```kotlin
micHost.withMicrophone { mic ->
    coroutineScope {
        val controls = launch { awaitUserStop(); mic.stop() }
        try {
            readyAsr.recognize(mic, Language.auto()).collect { update ->
                render(update.text)
            }
        } finally {
            controls.cancelAndJoin()
        }
    }
    // Cancel the owning scope to abort instead of draining.
}
```

The scoped microphone creates one SDK-factory single-use PCM source.
The provisional `OwnedAudioInput` SPI lets the real ASR use that exact
source's pre-native claim, not an independent wrapper around its flow.
Direct PCM collection uses the same claim; claiming it again is rejected
without stopping its first collector. Custom capture adapters must return
the same canonical nonreplayable SDK source for their entire attempt.
The SDK cannot infer ownership of unrelated wrappers around a hot flow.

## Android: foreground Activity host owns permissions

```kotlin
val access = AndroidMicrophoneAccess()
val micHost = createAndroidMicrophoneHost(access)
access.foreground(true)
check(access.beginPermissionCheck())
// The app's actual runtime permission callback supplies the observation.
// It must declare/request RECORD_AUDIO itself if it chooses to record.
access.permissionResult(observedPermission)
// After first permission dialog, wait for a fresh foreground Start.
// Already-granted explicit action may arm directly.
check(access.explicitStart())
```

Use the same scoped `micHost.withMicrophone { mic -> asr.recognize(mic,
Language.auto()) ... }` task as above. Feed actual Activity foreground
loss/revocation to `foreground(false)`/`revoke()`; explicit cancel
cancels the owning scope and latches `cancel()`. Host observations of
system mute, device loss or interruption can latch
`privacyMuted()`, `deviceLost()`, `interrupted()`. Never recreate an
attempt automatically after a fault. No SDK permission request,
foreground service, route selection, storage or settings action;
background capture is out of scope. Actual app owns Android permission
rationale, callbacks, lifecycle and OS-specific policy.

The adapter requests bounded 16 kHz mono PCM16, normalizes actual short
samples (signed /32768), reads nonblocking on one structured IO worker,
and delivers canonical PCM through the existing ring. Unsupported
formats fail typed; no route/rate fallback or synthesized silence.
Normal Stop drains admitted reads, not arbitrary unread platform buffer;
abort/fault discards pending PCM. The worker stops and releases the one
recorder once before normal EOF. Observe the active recorder's route
(API23) and client-silenced configuration (API29+); pre29 and
unobservable HAL/OS mute/drop cannot be inferred from zero samples.
No hard driver timeout or physical privacy claim.

See [compile-only Android evidence](../docs/evidence/G8-android-audio.md)
and [public usage sample](../spikes/android-audio-consumer/). Actual
physical arm64/x86 and permission negatives remain separate.

## Components and constraints

- `NativeAudioRing`: dedicated SPSC native mono ring allocated up front.
  Input is interleaved normalized Float32, 16k/44.1k/48k, 1–8 channels,
  equal-weight normalized downmix (opposite phase cancels, no magnitude
  rectification), contiguous native-rate zero-relative Long frame index.
  Maximum ring 262,144 frames, maximum callback block 4,096 frames. The
  plant must provide a stable borrowed input buffer until offer returns.
  Invalid offset/count, nonfinite/out-of-range sample, discontinuity or
  overlapping producer/reader fail explicitly. Validation and copy stay
  unpublished until the complete block is valid; overrun fails the
  attempt rather than overwriting or dropping frames. The callback path
  has no explicit allocation, suspension, mutex, channel/flow signaling,
  user callbacks, logging or file I/O. Common atomic publication is SPSC,
  not an MPMC queue; actual real-time lock-free/no-allocation and latency
  behavior for the platform compiler and capture driver remain unverified.
- `RationalResampler`: stateful integer-phase FIR, 129-tap Blackman-window
  sinc, 7 kHz cutoff, unity DC per phase (16k exact passthrough). 48k has
  one phase, 44.1k has 160. Maintains fixed 129-sample history and 64 native
  samples look-ahead (~1.33/1.45 ms DSP look-ahead, not end-to-end latency).
  Source edges zero-extend the centered FIR only, output instants are
  within actual native duration: ceil(N*16000/sourceRate), integer output
  frames starting at zero with exact rational time basis. No fabricated
  gap/tail time. Caller partition, ring wrap and worker read sizes do
  not change the output. Valid FIR ringing may exceed full scale; clamp
  only the finite Float32 result and count actual saturation (not sub-ULP
  double roundoff). Normalized input is never sanitized; NaN or outside
  [-1,1] aborts. Normal speech-band test amplitudes remain unity within
  measured tolerance. Extreme full-scale step count is explicit, not
  hidden and not an assertion that clipping is impossible.
- `BufferedCaptureSession`: accepted internal `CaptureBackendSession`
  seam, single PCM collector, immutable chunks bounded 1–1600 frames,
  worker read storage bounded 1–4096 frames and one in-flight output.
  Ring backpressure is finite capacity with explicit overrun, not callback
  blocking. Independent structured monitor polls sticky first faults
  with configured 1–20 ms delay (no wall-clock scheduling guarantee).
  Its scope must be supplied by the authorized host, not detached or
  derived from a shielded NonCancellable start. Stop seals input
  immediately, does not await consumer; any already admitted callback
  settles before EOF. Reader drains exact tail. Close/cancel/fault aborts
  pending data, wakes the worker through state/poll, and settles one
  monitor release; an already admitted downstream chunk may be in flight.
  Actual adapters must halt the physical producer at stop and release it
  at close; this common in-memory session has no physical device to halt.
- `withRecordingSink(config, explicitDestination) { mic -> … }`: internal
  opt-in at the same authorization scope; no sink/default file/log/upload.
  Tees the same bounded PCM chunks before the downstream consumes them,
  so slow disk pressure can explicitly overrun the ring. RIFF/WAVE PCM16
  little-endian mono 16k, exact count/quantization (nearest, signed
  endpoints), checked unsigned 32-bit RIFF size, no RF64. Exact final
  header written after successful scoped capture drain, then truncate and
  cancellable flush/prepare. Only after that and an active owning Job
  may the host perform the short non-suspending atomic commit; cancellation
  before admission, partial/zero-progress write failure, header/truncate/
  flush/commit failure or capture abort disposes/quarantines only the
  owned stage via shielded bounded abort. A valid committed file cannot
  be rolled back by cancellation after its atomic publication point.
  Sink failure after successful PCM capture is still sink failure, never
  falsely reports a completed WAV or ASR task. No global file path, no
  default file API; host owns exclusive staging, permissions and commit
  policy. JVM scratch adapter is test-only, not a public storage API.

At max proposed bounds ring ≤1 MiB (mono Float32), phase table ≤160×129
doubles (~161 KiB), history 129 floats, worker input ≤16 KiB and output
≤6.25 KiB plus bounded copied chunk, WAV conversion buffer 3.2 KiB.
Consumer retention outside this data plane and platform hardware buffers
are not included. No retention of source history beyond ring/FIR window.
These are allocation bounds, not measured platform heap or realtime budget.

## Reproduce (existing pinned tools; no device/browser)

Use the actual project and isolated caches in [testing.md](../docs/testing.md).
Run the optional module tests explicitly:

```sh
python3 scripts/test-project.py -m tinyasr-audio -p jvm -p macosArm64
```

These tests exercise injected in-memory backends, the bounded ring/resampler,
scoped authorization/stop/cancellation and explicit scratch WAV destination.
The actual public recognition smoke uses the staged core JAR and finite
public PCM as documented in [the integration evidence](../docs/evidence/G8-public-audio.md).
No private recordings, user-selected devices or microphone access.

The historical [desktop C/JNI/cinterop harnesses](desktop/README.md)
remain in their own archived proposal graph; their prior foreground Mac
physical capture evidence is separate from the production common module.
Ordinary public Mac JVM and opt-in Native artifact consumers pass
no-device tests. Actual physical capture with these artifacts and host app
identities, physical privacy-negative tests and additional platforms
remain open. See [Mac JVM packaging](../docs/evidence/G8-mac-jvm-factory.md)
and [Mac Native local packaging](../docs/evidence/G8-mac-native-factory.md)
for actual source-free consumer instructions and limits.
