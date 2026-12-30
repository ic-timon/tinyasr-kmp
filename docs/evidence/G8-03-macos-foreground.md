# G8-03 Mac arm64 foreground adapter (partial #21)

**Related #21, not a closing reference.** The pinned miniaudio 0.11.26
dependency with MIT-0 was owner-approved in #71. This slice compiles an
actual CoreAudio backend and dedicated opt-in foreground test app, not a
published SDK and not an actual capture result. The app was **never
launched**; no microphone access, device enumeration, permission query
or prompt, privacy setting, playback, raw audio, upload, release or
personal-device access occurred. Actual Mac physical P4 and independent
JVM/Native real capture, other hosts and all G8 packaging gates remain.

## Native owner and real driver

The exact five upstream inputs are fetched only at commit
877ea4a7c2601c7b0f2a44e83dfac42e6470fea6 and verified by size, SHA-256 and
Git blob. The source is outside the repository in isolated scratch. The
original license/attribution in [NOTICE](../third-party/NOTICE.md) is
unchanged. mac_miniaudio.c uses CoreAudio-only compilation and explicitly
resolves the currently selected default input **UID** after host
authorization. An explicit UID is required because pinned miniaudio's
CoreAudio default-device tracking can reinitialize and start another
device on default-device change (see pinned miniaudio.h
ma_default_device_changed__coreaudio). This driver never requests
miniaudio's default-device tracking; negotiated device ID/backend and
explicit non-default flag are verified. Native negotiated
16/44.1/48 kHz, 1–8 channels, f32 conversion only; reject mismatch between
internal and callback rate/channels, no silent SRC/downmix/routing. No
device name, UID or route information is printed or stored. Actual
hardware rate and permission behavior untested.

The driver allocates only during host preparation. The borrowed callback
goes to the existing lock-free bounded native mono SPSC ring, with the
same exact sample/index/range checks, overrun and sticky fault. Callback
does not invoke Kotlin/JVM, allocate, lock, log, perform I/O or wait for
downstream; the miniaudio library/OS scheduling behavior still needs
physical evidence. Atomics for driver userdata/fault and ring checked
lock-free on creation. A worker polls default-input route identity,
device-alive, device-running and input mute properties only for an active
authorized owner. Mute property is not universal; zero samples are not
interpreted as mute, permission denial or a hardware gap. Hardware gaps
that the driver does not expose cannot be inferred from contiguous
delivered indices. Notification stopped unexpectedly, rerouted/unlocked,
interruption and host permission/focus changes become sticky terminal
outcomes. No fallback, auto-resume or retry; eventual actual notification
coverage and driver-induced silence/gap/mute behavior require testing.

One process-local exclusive foreground owner with positive monotonically
increasing token in a separate namespace from ring handles. C worker/
control calls serialize under one control mutex, **outside** callback.
Preparation owns the private ring token and lifetime lease before start;
explicit stop seals admission, physically stops/uninitializes miniaudio
and waits for its callback lifetime to settle before releasing that
lease. Only then does the wrapper permit external read/drain/status.
Abort closes producer and retains sticky reason; close invalidates owner
and frees once, returning separate terminal receipt and physical release
result. Failure to stop is a typed release failure, not DRAINED.
Unconsumed ring cannot report successful drain. Owned ring cells scrubbed
after all leases settle. Native start/stop/uninit may block inside OS
driver calls; no claim of interruptible driver calls, hard 5-second
shutdown, or formal real-time certification.

## Kotlin and host boundary

Actual JNI and registered Kotlin/Native cinterop use the same C owner,
driver and native ring; exposed only in the isolated Mac projection.
Internal `MacCaptureBackend` implements the accepted G8-01 injectable
backend with a host-supplied permission/focus delegate. Passive inspect
uses host cached snapshot, requests only in explicit action. A host must
latch any revocation or loss of focus until a new explicit authorization
(the StateFlow may conflate transient updates). No concrete public
permission factory or common core API change. Default dispatcher worker
uses existing G8-02 bounded downmix/resampler/handoff; no duplicate
Kotlin ring and rendezvous Flow boundary. Both potentially prompting
native prepare and physical start execute in caller's cancellable
prepare; if cancellation happens during synchronous OS work, the local
token remains owned and closes upon return, no start after cancellation
between open and start. Actual start belongs in preparation rather than
shielded scope claim. Claim is just nonprompt transfer. A launched,
unclaimed preparation expires after a 1-second software budget (subject
to scheduling/driver release); revoke/focus-loss aborts. No detached
background work; the existing G8-01 coordinator retains cancellation,
sticky outcome and independent release settlement.

The dedicated AppKit harness is separate native C-worker validation, not
an assertion about Kotlin physical runtime. User manually launches the
local test bundle, sees an idle screen, and explicitly chooses **Start
5-second test**. Only that action checks/request AVFoundation microphone
authorization; no TCC edits, permission prompt automation or automatic
retry. If granted/foreground, a worker opens and starts the exact
driver; Cancel or focus loss wins before a late start, and host checks
permission while running. A five-second target starts after successful
physical start; Stop drains; Cancel discards. App termination waits for
worker release; a blocked OS request or driver cannot be forcibly
dismissed by the harness. No data destination/network/file/audio output,
ASR/transcription or recording. The UI shows only successful aggregate
mono frames, source rate/channels and RMS, or failure/terminal/release
codes. Aborted aggregate discarded; ring and stack samples transient
only, no raw PCM printed or persisted (not a formal secure-memory
guarantee). One explicit attempt per app launch. No route enumeration/
settings manipulations by the build script.

Build locally with a local ad-hoc bundle signature only (no Developer
ID signing, entitlement changes, distribution identity, stable TCC
identity guarantee or release). Bundle has a single specific
NSMicrophoneUsageDescription; actual host policy and permission are
observed only if owner authorizes this physical test later. A foreground
manual test plan follows. Do not launch before independent review and
a separate user opt-in.

## Reproduction and current evidence

macOS 27.2.1 arm64 (26B131), Xcode 27.2 (27B52)/Apple clang 21.0.0,
Temurin 21.0.12+8, Kotlin Toolchain 0.15.0/Kotlin 2.5.0, coroutine
1.10.2, Python 3.14.7. Existing isolated pinned setup as in
[G8-03](G8-03.md), no global install/cache, isolated browser path and
GC disabled; no browser runtime.

```sh
# Exact upstream fetch+verify from desktop README, into isolated $work/upstream.
python3 tinyasr-audio/desktop/build-mac-foreground.py "$work/mac-build" "$work/upstream"
python3 tinyasr-audio/desktop/build-harness.py "$work/fake-build"
export TINYASR_DESKTOP_FAKE_LIBRARY="$work/fake-build/libtinyasr-capture-fake.dylib"
export TINYASR_DESKTOP_FAKE_SHA256="$(shasum -a 256 "$TINYASR_DESKTOP_FAKE_LIBRARY" | cut -d' ' -f1)"
export TINYASR_MAC_CAPTURE_LIBRARY="$work/mac-build/libtinyasr-mac-capture.dylib"
export TINYASR_MAC_CAPTURE_SHA256="$(shasum -a 256 "$TINYASR_MAC_CAPTURE_LIBRARY" | cut -d' ' -f1)"
python3 spikes/g8-03/mac-prepare.py "$work/project" "$work/upstream"
mkdir "$work/project/scripts"; cp scripts/test-project.py "$work/project/scripts/"
export PLAYWRIGHT_BROWSERS_PATH="$work/browser" PLAYWRIGHT_SKIP_BROWSER_GC=1
(cd "$work/project" && ./kotlin build --build-dir="$work/build")
(cd "$work/project" && python3 scripts/test-project.py -p jvm -p macosArm64 --build-dir="$work/build")
```

- Actual normal and ASan/UBSan C real-owner wrapper with injected inert
  driver, no CoreAudio device code linked into test, exact two-frame
  drain, separate hardware-token namespace, abandoned prepare, duplicate
  owner/close/start, failed open/start/release, sticky device-lost/mute/
  interrupted/revoked and close-after-abort cases. Deterministic concurrent
  stop/close: hold fake physical release, actual close cannot finish
  early, final unconsumed packet receipt ABORTED. Normal, ASan/UBSan
  and additionally TSan with the same synthetic owner harness passed;
  30 s bounded execution; no diagnostics. The existing C synthetic
  callback/JNI barrier tests and sanitized runs also passed.
- Actual arm64 miniaudio C/JNI and local app compile/link passed. App
  plist validated and local ad-hoc signature verified; no launch.
  Eight actual JNI exports exact, dependency closure: system
  CoreFoundation/CoreAudio/AudioToolbox/libSystem only; app adds AppKit,
  AVFoundation, Foundation and libobjc. Actual app executable SHA-256
  `16b48542f72678bb6819d17c3b9dd6615c9f4537bea519cf352b7d6d06c8431f`;
  real JNI SHA-256
  `a2d3ee99cce9c61386d544f343e3e74ea0c1211d6fb71c6195fa6828723467f9`
  (identical independent scratch rebuild); synthetic fake JNI SHA-256
  `78dcd071b7e61fa7d7457418261aec262eb9fd88c29269ebda906d27c96bf34b`.
- Actual isolated Kotlin real Mac projection plus synthetic suite: no
  real device API in tests. Real linked JNI/static adapter version and
  invalid owner tokens (read/start/status/seal/abort/close) safe without
  querying OS. Injected synthetic ring tests explicit successful scope
  drain through existing resampler, denied inspect/prepare, cancellation
  during held prepare closes late token without starting, one-second
  unclaimed expiry, revoke before transfer, and sticky foreground loss
  during transfer. Tests use fake calls for all valid ownership
  operations—physical JNI and Native real capture not exercised.
  **149/149** actual tests (JVM 71 audio +4 core; Native 70 audio +4
  core), zero failures/skips/aborts. An initial foreground-loss assertion
  expected only the collection exception; both targets correctly threw
  HostInactive at scope exit too. Corrected test asserts the actual
  terminal scope exception, release and no Delivered; rerun passed.
  Native static objects byte-identical with the independently built
  C/JNI objects for capture_bridge, mac_capture, mac_miniaudio. No
  production module graph or public API changes.

## Separate physical gates (not performed)

After independent review, root asks owner whether to run this exact
locally built test bundle, not silently activate capture. User opens the
app in Finder, then clicks Start 5-second test and personally chooses the
OS prompt action if shown. Keep app foreground; optional Stop or Cancel
controls. No user identifies or provides spoken content; ambient audio
is transient and not saved. User may share only result text or type the
displayed terminal/release result, not an audio file. Do not inspect
unrelated settings or permission history; do not automate click/allow.
A signed/entitled production host would need its own policy review.
Physical C app result cannot substitute for JVM or Kotlin/Native P4:
later dedicated host app per artifact with explicit delegated permission,
same native-format/live metrics and common PCM output count, real
stop/join/release plus cancellation/denial/revoke/interruption/device
unplug with human controls, actual indicator closure and driver
timing/gap behavior. No denial/revoke/unplug or privacy settings changes
without separate owner action. Windows/Linux/Intel/other architecture
build, actual device and independent consumer gates remain. #21 open.
