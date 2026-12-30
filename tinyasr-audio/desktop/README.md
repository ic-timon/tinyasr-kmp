# Desktop capture bridge candidate (G8-03)

A bounded shared C bridge with macOS arm64 JNI/cinterop test harnesses,
not a released desktop microphone SDK. The default synthetic harness
has no real capture, permission request, device enumeration, playback,
network or recording file API. The separate, explicitly opt-in Mac
foreground validation apps use the approved pinned CoreAudio/miniaudio
adapter and have recorded successful aggregate C, JVM and Native
attempts; they are not permission/device-negative or platform-support
certification. Never launch or exercise physical capture without fresh
owner authorization. Other desktop OS/architectures and runtime gates
remain open. See [G8-03 evidence](../../docs/evidence/G8-03.md).

## Provenance and license decision

Official [miniaudio 0.11.26 release](https://github.com/mackron/miniaudio/releases/tag/0.11.26)
(2026-10-31), [exact upstream commit](https://github.com/mackron/miniaudio/tree/877ea4a7c2601c7b0f2a44e83dfac42e6470fea6)
and tree are fixed in [miniaudio-candidate.lock.json](miniaudio-candidate.lock.json).
The official tree's five blob IDs, bytes and SHA-256 independently match
downloaded exact raw source/license/docs. The exact standalone license is
retained [unmodified](../../docs/third-party/licenses/miniaudio-0.11.26-LICENSE.txt);
no upstream implementation source or binary is committed. Fetch on demand
by the fixed commit and verify all five files before compiling.

Upstream offers **Unlicense OR MIT-0 (MIT No Attribution)**. The fixed
standalone LICENSE states copyright 2025 David Reid; the header's MIT-0
statement states copyright 2026 David Reid. Retain both individually. Owner Timon approved miniaudio 0.11.26 +
MIT-0 on 2026-12-30 at 23:37 UTC+8. MIT-0 avoids relying on a
public-domain dedication across jurisdictions. The SDK's Apache-2.0
license is unchanged; miniaudio retains its distinct MIT-0 license,
upstream attribution/disclaimer and project NOTICE. The approved exact
source dependency is retrieved and verified in isolated build scratch,
not vendored wholesale or prebuilt. Approval of dependency inclusion
and license is not authorization to activate a microphone, change host
privacy settings, distribute SDK binaries or release. Official [license file at revision](https://github.com/mackron/miniaudio/blob/877ea4a7c2601c7b0f2a44e83dfac42e6470fea6/LICENSE)
and [upstream manual](https://miniaud.io/docs/manual/) are authoritative.

Only this exact `miniaudio.c/.h` candidate is compiled, with explicit
CoreAudio-only macro selection, no null fallback, no decoding/encoding,
engine/resource manager/node graph/generation, and no runtime linking
on the Mac candidate. The header includes code for bundled decoder
families and optional stb_vorbis integration; these paths are disabled,
no extras or external codec source fetched. There is no generic
playback-exclusion macro asserted; the compiled candidate may contain
internal playback support. Our adapter config is capture-only and no
device call is reachable from the runnable synthetic code.

Actual Mac candidate link closure consists of the OS-supplied
CoreFoundation, CoreAudio, AudioToolbox and libSystem frameworks/libraries,
not bundled third-party code. Future Windows WASAPI uses Windows SDK and
system COM/audio facilities; Linux PulseAudio and ALSA need the actual
distro client libraries (e.g. libpulse/libasound) and system thread/dynamic
link/math facility where required. License/version inventory and source/
binary link closure of those selected system libraries must be verified on
each real host; do not bundle them or switch to another backend by
default. No decoder/codec dependency, Windows/Linux artifact or support
claim is approved by this candidate.

## Native boundary and device ownership

- A native callback receives stable borrowed interleaved f32 frames. The
  C callback core preallocates a bounded mono SPSC ring before start:
  1–8 channels, 16k/44.1k/48k supported rates, max 262,144 frames
  storage (~1 MiB), max 4,096 callback frames. Strict first native frame
  index, exact sample count, finite/range validation, Double mean downmix,
  all-or-nothing publication, explicit overrun and no silent overwrite.
  It never acquires the registry mutex, calls JNI/Kotlin/Flow/Channel,
  allocates, invokes user callbacks, logs, performs I/O or blocks on a
  collector. Lock-free atomics are checked at session creation; the
  validated optimized Mac arm64 callback object's code has no branch
  with link. That is not a realtime guarantee for upstream driver or
  another target. CPU scheduling, hardware gaps, actual driver behavior,
  route/policy notifications must be tested separately.
- Native token ABI uses bounded registry of 16 sessions (monotonic positive
  IDs, no reuse, no native pointer out to Kotlin). Registry lock/refcount
  only on control/worker lease paths. Close invalidates new token
  admission, waits already-admitted short leases and frees exactly once;
  repeat raw close stale. C callback uses a directly leased private
  pointer and lock-free state; it cannot acquire/release registry lease.
  Fake push acquires a lease from test/control code, calls actual callback
  core, then releases. The deterministic close test holds a lease barrier
  *outside* the callback, verifies close waits without admitting new
  leases, then releases and joins. Actual lifetime device owner must
  acquire a lease before registering userdata, physically stop/join callback
  thread and release lifetime lease **before** calling close. The common
  bridge does not pretend a blocked native driver will stop automatically.
- JNI copies only on worker threads, never PrimitiveArrayCritical across
  a lock. Kotlin/Native statically links the same C source, pins worker
  arrays only within C call. Common input seam directly consumes native
  mono ring into existing approved resampler/immutable chunks: no parallel
  Kotlin input ring, second downmix/resampler or VM callback. Token,
  packet first-frame index, exact count and ABI validated. Synthetic JNI
  loads only a caller-explicit scratch dylib with expected digest, no
  packaged platform loader; expected digest is supplied from the trusted
  exclusive build, not a remote attestation.
- Separate terminal close receipt records DRAINED vs explicit abort/first
  sticky fault at native release admission, independent of cleanup result.
  The ring read cursor frees copied cells before packet admission; external
  drain status/close requires no active consuming packet. Worker packet
  metadata/EOF is admitted under the control registry mutex shared with
  close; close winning before admission returns ABORTED (zero packet
  frames), whereas admitted final data permits DRAINED. The callback never
  takes this mutex. Tests hold a barrier just after the cursor advances,
  before packet admission, in test-only executables. Late revoke/unplug/abort after worker EOF but before native close is
  surfaced to accepted capture coordinator and can't mark false Delivered.
  Resampler and capture lifecycle semantics remain as in G8-01/02; no
  synthetic runtime is an actual permission/access proof.

The candidate miniaudio adapter constructs capture config for one backend
(CoreAudio choice), exact requested format/rate/channels, no auto SRC/
routing where the API supports those switches, no nominal sample-rate
change. Actual host must verify both negotiated and internal native channel/
sample rates before start; only native integer→f32 format conversion may
be used, never hidden resampling/downmix. Callback validates again.
The bridge knows contiguous delivered native callback sequence, not
hardware timestamps or drops concealed by a driver. Upstream docs note
that notification coverage/rerouting differs by backend; actual host
must independently observe policy/route/revocation/stream gaps and abort
where required. No automatic retry/route fallback/null device.

## Reproduce without permission or hardware

Use existing pinned Xcode 27.2/27B52, Temurin JDK21, Kotlin Toolchain 0.15.0,
Kotlin 2.5.0, Python 3.14.7 and isolated dependency/bootstrap cache from
[testing](../../docs/testing.md). From repository root:

```sh
work="$(mktemp -d /tmp/tinyasr-desktop.XXXXXX)"
# Pure synthetic C + ASan/UBSan + JNI/static archive.
python3 tinyasr-audio/desktop/build-harness.py "$work/c-build"
export TINYASR_DESKTOP_FAKE_LIBRARY="$work/c-build/libtinyasr-capture-fake.dylib"
export TINYASR_DESKTOP_FAKE_SHA256="$(shasum -a 256 "$TINYASR_DESKTOP_FAKE_LIBRARY" | cut -d' ' -f1)"
python3 spikes/g8-03/prepare.py "$work/project"
mkdir "$work/project/scripts"
cp scripts/test-project.py "$work/project/scripts/"
export PLAYWRIGHT_BROWSERS_PATH="$work/browser"
export PLAYWRIGHT_SKIP_BROWSER_GC=1
(cd "$work/project" && ./kotlin build --build-dir="$work/build")
(cd "$work/project" && python3 scripts/test-project.py -p jvm -p macosArm64 --build-dir="$work/build")
```

Optional exact candidate acquisition in dedicated scratch **for compile/link
inspection only**, not source vendoring or device open:

```sh
mkdir "$work/upstream"
rev=877ea4a7c2601c7b0f2a44e83dfac42e6470fea6
for f in miniaudio.c miniaudio.h LICENSE README.md CHANGES.md; do
  curl -fsSL --max-time 180 --proto '=https' \
    "https://raw.githubusercontent.com/mackron/miniaudio/$rev/$f" -o "$work/upstream/$f"
done
python3 tinyasr-audio/desktop/verify-miniaudio.py "$work/upstream"
python3 tinyasr-audio/desktop/build-harness.py "$work/c-candidate" --candidate "$work/upstream"
# Do not load/execute libcandidate-not-for-use.dylib.
```

## Next gates

1. Exact miniaudio 0.11.26/MIT-0 inclusion approved; pinned dependency
   inventory and original license retained. Synthetic partial PR only;
   no actual capture or release approval.
2. Actual platform host delegates still required: macOS signed/entitled
   host TCC/NSMicrophoneUsageDescription as applicable, foreground explicit
   user-triggered authorization/acquisition, independent device availability;
   Windows application model and privacy settings/potential prompt; Linux
   session/portal/server access, no universal permission Boolean.
3. Implement explicit bounded hardware start/stop/join and notification
   authority using selected backend only. Dedicated physical Mac test
   requires a separate user-authorized action and permission, default
   no sink/storage/network; measure capture, denial/interruption/unplug,
   state/release and realtime callback behavior. No auto-resume or hidden
   physical capture.
4. Linux/Windows/other approved architecture hosts, policies, compile and
   independent real capture/consumer evidence later. No unsupported branch
   pretend-green, no paid resources or new installs here. #21 remains
   open until its actual OS/arch gates or formal scope change.

## Mac foreground validation sub-slice

See the [privacy/device-negative acceptance runbook](../../docs/evidence/G8-03-macos-privacy-acceptance.md) for prior actual positive and failed observations, additional device-free task regression, and future separately authorized manual tests.

See [actual Mac compile/link and host validation evidence](../../docs/evidence/G8-03-macos-foreground.md).
The real driver and dedicated test app are built only on the approved
exact source pin in isolated scratch by `build-mac-foreground.py`.
The script never launches the app or queries microphone permission.
The tested Kotlin projection links the same actual core, using injected
synthetic capture and invalid-token-only real binding probes. Only a
separate user-authorized explicit foreground Start can initiate physical
capture. The partial Mac slice does not certify P4 or close #21.
