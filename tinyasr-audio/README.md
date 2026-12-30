# Optional audio data plane (G8-02 staged common source)

This is actual bounded common Kotlin data-plane code, not a hardware
capture SDK. The owner-approved [G8-01 contract](../docs/audio-contract-proposal.md)
defines an optional audio→core PCM dependency; the production core's
public PCM/task facade is still staged separately (#22 and related
implementation gates). Do **not** add a reverse dependency, re-export an
experimental API, or silently turn the accepted G1-02 compile-only facade
into a real recognizer.

The source lives here for the future optional module. It compiles now
together with the exact accepted G8-01 scoped authorization/lifecycle seam
and G1-02 PCM declarations in an isolated graph; no production graph or
existing core source is changed. Concrete platform factories, real-time
ports, permission and routing behavior and file destinations remain
platform/consumer gates. The package and internal API are not frozen.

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

From repository root, using isolated Toolchain dependency/bootstrap caches
as in [testing.md](../docs/testing.md):

```sh
work="$(mktemp -d /tmp/tinyasr-audio.XXXXXX)"
python3 spikes/g8-01/prepare.py --data-plane --all-targets "$work/project"
mkdir "$work/project/scripts"
cp scripts/test-project.py "$work/project/scripts/"
export PLAYWRIGHT_BROWSERS_PATH="$work/browser"
export PLAYWRIGHT_SKIP_BROWSER_GC=1
(cd "$work/project" && ./kotlin build --build-dir="$work/build")
(cd "$work/project" && python3 scripts/test-project.py -p jvm -p macosArm64 -p android --build-dir="$work/build")
```

The projection compiles JVM, Android, macosArm64 and wasmJs; actual safe
tests run JVM, macOS Native and Android **host JVM** (no APK/device,
browser or Web audio runtime). Synthetic arithmetic waveforms only.
JVM tests explicitly use a temporary stage/output directory and verify
actual RIFF bytes and interrupted scratch cleanup. No private recordings,
model assets, user directory outputs, or microphone access. See
[G8-02 evidence](../docs/evidence/G8-02.md).

The partial [desktop synthetic C/JNI/cinterop bridge candidate](desktop/README.md)
(G8-03) reuses this common data plane through an internal native mono ingress
seam. It has no real microphone port in the runnable harness; candidate
miniaudio license selection, host permissions and physical tests remain
separate gates.
