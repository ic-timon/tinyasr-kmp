# G8 Mac JVM foreground factory (partial)

Related #21/#22; both remain open. The optional production JVM module
now exposes `MacMicrophoneAccess` (one explicit foreground attempt) and
`createMacMicrophoneHost(access)`. See [audio usage](../../tinyasr-audio/README.md).
No OS permission query/request, driver activation, storage, playback or
network at factory creation. The application observes real OS permission,
foreground and revocation and owns its permission identity/configuration.
A permission result only reaches Ready. A fresh explicit foreground
Start is required after a first system dialog; an already-granted
explicit action may record the grant and arm immediately. Focus loss
after arming, revoke and cancel latch terminal state; no auto-resume.
Host delegate and admission serialize the actual worker Job and cached
host state immediately before prepare/start, not across a potentially
blocking native driver call. Cancellation after admission is cleanup-on-
return, not a hard OS interruption promise.

The actual backend reuses the reviewed C ring, CoreAudio-only pinned
miniaudio implementation, private context no-device-wide-write shim,
existing resource ownership and scoped data plane; no fake JNI export.
The prior desktop harnesses still project the exact previously reviewed
bridge/host source bytes. The independent review identified a newly added
production-only JVM test leaking into the archived mock graph; the historical
JVM test allowlist now excludes it. Full base/current Mac projection
`diff -qr` is empty, not only the bridge files. Actual production test
source remains unchanged and included in the 60/60 receipt. The new candidate is not asserted to inherit
the physical permission identity or proof of those apps.

## Opt-in package (not publication)

Build normal `tinyasr-audio` JVM with the pinned project wrapper (see
[testing.md](../testing.md)); the default/core-only build never retrieves
miniaudio. With the already supplied exact [source lock](../../tinyasr-audio/desktop/miniaudio-candidate.lock.json)
and explicit output into a new scratch path:

```sh
./kotlin build -m tinyasr-audio -p jvm --build-dir=<scratch/build>
python3 tinyasr-audio/stage-mac-jvm.py \
  --jar <scratch/build/tasks/_tinyasr-audio_jarJvm/tinyasr-audio-jvm.jar> \
  --miniaudio <verified-source-dir> --output <scratch/tinyasr-audio-jvm.jar>
```

Stage verifies original and copied exact miniaudio file size/SHA256/Git
blob, pinned Xcode/JDK, links arm64, limits export names to eight actual
JNI methods, verifies install name, system framework closure and local
ad-hoc code signature, packages unchanged Kotlin entries and exact
resource/manifest pair plus SDK Apache-2.0 and miniaudio MIT-0 original
license/2025 and 2026 notices. No native binary committed, no overwrite
of existing stage. Runtime validates exactly the same defining local
physical JAR, bounded resource manifest/length/SHA256/Mach-O/ABI1;
private owner-only extraction under trusted POSIX ancestry, unlink on
settlement. No arbitrary path, cache/library/classpath search or retry.
Trusted producer JAR, JVM and local build inputs are required; not a
publisher signature/ACL audit or protection against same-UID/JVM control.

## Actual no-device evidence

Mac ARM64 27.2.1 (26B131), Xcode 27.2 (27B52), pinned JDK 21.0.12,
Kotlin Toolchain 0.15.0/Kotlin 2.5.0. Existing approved miniaudio
0.11.26 commit `877ea4a7c2601c7b0f2a44e83dfac42e6470fea6`, no downloads.
All builds and executions isolated with external network denied.

- Actual production module JVM build PASS; `scripts/test-project.py -p jvm -m tinyasr-audio`:
  60/60, no skips. Includes denied/unarmed, focus/prompt handoff, and
  cancellation during inert version probe before native prepare (zero opens).
- Actual shared common Mac Native module build/link PASS (no Native hardware
  binding or runtime test; pinned Native debug cache symbol warnings observed).
- Exact staged local audio JAR: 328039 bytes, SHA256
  `9a94ba5fb7fa2357f01d09886d44a6be70e998b8d0724ee657e5b95560e7ac02`.
  Native dylib 166736 bytes SHA256
  `08a39eb1dd99c32880e5cc1376e8c565ed5bf99fd25e7642b8f90f4f28feb5b3`,
  actual exact eight exports, install name/dependency closure and signature verification PASS.
- Source-free ordinary public SDK consumer: stage this audio JAR in a
  new scratch Maven repository as `org.tinyasr.g8check:tinyasr-audio-jvm:0.0.1-g8`
  with existing pinned `kotlinx-coroutines-core-jvm:1.10.2` and staged
  core `org.tinyasr.g2check:tinyasr-kmp-jvm:0.0.1-g2-07` dependencies.
  Actual core JAR SHA256
  `a17e5e0076b8f0d4596f1d4c819697de768f2505740f4fb124df7dc33a3ee6e6`
  unchanged from [G8 integration](G8-public-audio.md). Separate scratch
  Amper JVM app depends solely on audio coordinate; use
  `spikes/g8-public-mac-audio/Usage.kt` as `src/main.kt`, set explicit
  scratch Maven-local/cache and existing `TINYASR_PUBLIC_FIXTURES`, run
  `./kotlin run -m app -p jvm`. PASS public denial/unarmed/focus gates
  and real existing English PCM recognition. No core/audio producer or
  friend source, no actual permission/device calls.
- Separate deliberate internal link-only app same package inputs with
  `LinkOnly.kt` as `src/main.kt`, `./kotlin run -m link -p jvm`: PASS
  actual same-codeSource JNI loader ABI1, repeated load and stale token0.
  Uses reflection strictly for private version/status probe, never
  prepare/start; not public runtime capture evidence.

No physical capture app launch, real OS permission query, microphone, device enumeration,
raw/private recordings, system settings, new dependency or release.
Physical signed host factory capture, privacy-negative actual tests,
Native public hardware factory packaging and other platforms remain open.
