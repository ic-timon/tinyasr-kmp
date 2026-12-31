# Optional Web audio (Related #48, private development)

The real optional `tinyasr-audio` module now also targets **wasmJs**
(Kotlin/Wasm, not JS-IR). Its core-only dependency direction is unchanged.
This is a production-shaped, opt-in adapter and a **synthetic media proof
only**, not actual browser microphone acceptance.

## Host owns the permission and user gesture

Serve the two explicit same-origin [audio sidecars](../../tinyasr-audio/web)
alongside the already configured Web SDK Worker. Load the inert runtime
before a user action. Both URLs are normalized and checked for same-origin
HTTP(S), malformed URL syntax and embedded credentials before import or
acquisition; callable probe/begin exports required after import. Use trusted
static sidecars on your own origin. The application provides the actual browser
`getUserMedia` callback (no SDK permission query/request, enumeration,
retry, or automatic restart). Its returned stream and every track are
exclusively transferred; never supply a stream shared with host playback
or another component. Same-realm MediaStream with one live audio track
and no extra tracks is required.

```kotlin
val runtime = loadBrowserMicrophoneRuntime("/capture.mjs", "/capture-worklet.mjs")
val access = BrowserMicrophoneAccess()
access.foreground(true) // actual host-observed foreground
val host = createBrowserMicrophoneHost(access, runtime, ::hostAcquire)

// Explicit permission-check action, only when permission is unresolved:
val observation = runtime.probePermission(access, ::hostAcquire)
// Granted means Ready only; the probe stream is stopped/discarded.

// Separate foreground Start action after first grant:
if (access.explicitStart()) {
    host.withMicrophone { mic ->
        asr.recognize(mic, Language.English).collect { update -> /* render */ }
    }
}
```

`hostAcquire: () -> Promise<JsAny>` is the host's own synchronous
gesture-bound initiation of `navigator.mediaDevices.getUserMedia` with
audio-only constraints. Do not suspend before initiating the user action
(e.g. launch the gesture coroutine undispatched and preload model/runtime).
If permission is already known granted, the host can supply
`beginPermissionCheck()` + `permissionResult(Granted)` during the normal
explicit Start gesture; do not unnecessarily create a probe stream.
For first grant, `probePermission` always stops the returned track before
Ready, including a late settlement after coroutine cancellation. A
pending browser prompt itself cannot be forcibly cancelled by this SDK;
the owned late-settlement handler survives the caller. Denied/unknown
remain typed, no silent retry.

Host must forward actual foreground/focus/visibility/navigation and
permission changes (`foreground(false)`, `revoke()`), stop through
`mic.stop()` (drain), or latch `cancel()` and cancel its owning coroutine
(abort). Actual page visibility/pagehide is also latched by the sidecar
during capture. Owned track ended/mute, disabled track observed during
admission/packet/stop, and interrupted AudioContext are failures, not
automatic retries. No inferred mute from silence or recording
while backgrounded. Create a fresh access object per fresh user attempt.

Secure context (HTTPS or browser-approved loopback) and AudioContext /
AudioWorkletNode availability are checked before host acquisition. Browser
iframe microphone Permissions-Policy, host user activation rules,
browser-specific prompt/track/AudioContext behavior, Safari/mobile and
actual hardware remain separate acceptance work. In particular, actual
zero-output AudioWorklet scheduling and browser AudioContext resume
without playback must be verified on real supported browsers, not inferred
from the fake proof. No real OS audio route/latency/permission claim.

## Owned capture and bounded transport

Only after explicit admission the sidecar owns an AudioContext, resumes it
before awaiting the stream (to preserve the user gesture where possible),
and installs an AudioWorklet with one input and **zero outputs**, never
connects to destination, and does not request cross-origin isolation.
Rechecks host/job admission between asynchronous resource stages. Abort
immediately stops any known owned tracks and disconnects owned nodes;
late successful media promise resolution stops its own tracks. No SDK
mediaDevices invocation or implicit network beyond the explicitly supplied
same-origin module/worklet. Context closure receipt is bounded to five
seconds; failed/unknown physical settlement is not Delivered.

Actual rate must be 16k/44.1k/48k, 1–8 planar Float32 channels; fixed
channels within an attempt, contiguous Worklet render-frame indices,
finite normalized data. Worklet equal-weight downmixes into preallocated
2048-frame blocks, with two buffers and at most one transferable block
awaiting acknowledgement on a MessagePort (no SharedArrayBuffer). A second
full block before ACK fails Overrun, never silently drops samples. ACK
returns ownership of the released ArrayBuffer. Kotlin copies only bounded
blocks into the existing 32768 native-frame mono ring, uses the common
resampler and single-use OwnedAudioInput. Normal stop immediately stops
the owned track, disconnects input and explicitly flushes already-buffered
partial worklet tail; requires a bounded successful drain receipt. Host
fault/cancellation during stop discards pending output. No PCM is saved,
uploaded or played. Browser scheduling, upstream media resampling/gaps
and memory behavior on a real audio thread are not proven by this slice.

## Private local proof

Use the existing [Web private producer/consumer instructions](../g5-04-kotlin-web/README.md):
copy actual core sources with its existing wasm-only producer YAML; add
actual audio `src`/`src@wasmJs` and [audio.module.yaml](audio.module.yaml)
in the same private producer. Both modules publish only to isolated
scratch MavenLocal using the existing pinned Kotlin Toolchain 0.15 /
Kotlin 2.5.0 and explicit private bootstrap/cache/JDK/home. Separate
source-free [ordinary consumer](Main.kt) depends only on
[the audio coordinate](consumer.module.yaml), transitively core; no
friend path or producer sources. Build wasmJs offline. Run the existing
isolated Worker checker with `--typed-app <compiled app dir> --audio`
and explicit pinned Wasm/fixture/model/headless-shell paths, as in the
linked instructions. The test entry [installs fake media APIs first](entry.mjs).
No actual media API/AudioContext/audio device/permission calls occur.
The actual processor implementation runs synthetically on the test page,
with real asynchronous MessageChannel transfer/ACK, not on an actual
audio realtime thread. The ordinary Kotlin task and API10 ASR Worker
execute for real in isolated pinned Chromium.

On macOS ARM64 actual offline compile/private publication and source-free
consumer link succeeded. Audio KLIB 181979 bytes SHA256
`19765a34b65aef611734d1253e4436cb690ffa7cf27d1cdd8f0d26f6193791c5`;
core KLIB 374598 bytes SHA256
`0d0245a82545c781c14bd6d7af5a7e238ff63411525332f069b0eca9ce6f2375`;
app Wasm 3305133 bytes SHA256
`39f39cc111e5551214e015ada89d383b7602bdda4b682e7777be8a0fe152cec3`.
Worklet SHA256 `082dc6189b919f7bebe470eeeea42e101e145246ff4ec845a976fac55ee2a600`;
capture sidecar SHA256 `a0738f7e1cad1d3163b20959202bf109ed91e4accb5309da8056b168642aed68`.

Actual private pinned Chromium headless shell 1248: invalid module/worklet
URLs (cross-origin, malformed, credentials) and same-origin module with
missing exports reject before any fake acquisition/context. Synthetic probe
stopped (no context), unarmed no second host acquire, cancelled pending
Start stopped a late track, fresh explicit Start flowed the existing
120640-frame English PCM fixture
([attribution](../../tests/fixtures/NOTICE.md)) through the actual
worklet code, bounded transfer, Kotlin data plane and
`recognize(mic, Language.English)`. Final LIVE17 timed units/text exactly
matched same-mode direct PCM; Delivered(120640)/Released, two model source
calls. Two full blocks without ACK raised typed Overrun and released
the fake resources. All tests used fake media acquisition/context/nodes;
actual fixture inference uses existing pinned dev-only ABI10 Wasm
`feaf674f85b66ff80243397f3c10f103d5eef92ffae277490601ea45af2eb0e7`.
No new model or dependency acquisition, public registry, default caches,
browser permissions, real media hardware, physical devices, Safari or
release. #48 and its formal #40 dependency remain open.
