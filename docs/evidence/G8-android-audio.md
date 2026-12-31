# G8 Android optional audio adapter (implementation only)

Related #23/#19; both remain open. The production optional audio module
now targets Android minSdk23 alongside JVM/macOS Native.
`AndroidMicrophoneAccess` and `createAndroidMicrophoneHost` are
platform-specific entry points using the same cached host-owned explicit
authorization/latch as Mac. Shared `OwnedAudioInput`, scoped capture,
bounded ring, stop/drain and actual SDK recognition API are unchanged.
See [host usage](../../tinyasr-audio/README.md).

No SDK permission query/request, implicit retry, network, settings, service,
background recording, route selection, file, or microphone before explicit
foreground authorization. The app declares/requests RECORD_AUDIO only
if it chooses to use the factory on a device. A first permission dialog
may change focus; after a grant wait for a fresh explicit foreground
Start. An existing grant may be consumed in the current explicit action.
The host must notify actual focus loss/revocation/cancel/interruption,
privacy mute or device loss. Each attempt is one-shot.

Actual AudioRecord.Builder requesting 16k mono PCM16 (unsupported
configuration fails typed; no hidden fallback). One structured IO worker
owns open/start, nonblocking bounded short reads, exact signed normalization
(sample/32768f), stop/release once; common SPSC ring enforces no overwrite,
contiguous SDK-delivered samples and typed overrun. Normal stop settles
admitted reads and releases before ring EOF; no wait for downstream
drain or promise to capture arbitrary unread AudioRecord buffer. Abort or
sticky fault discards pending data; any already admitted caller callback
is still subject to scope completion. Actual Job and cached host state
checked before driver admission; a blocking admitted driver call must
settle on return. No hard physical timing promise.

Only the active authorized recorder's established route is observed
(API23) and API29+ active configuration/client-silenced status; no
device inventory, OS permission query or synthetic silence. A previously
known route/config loss or observed silencing fails explicitly. Earlier
OS releases cannot reliably expose all silencing, and even later an
unobservable hardware/OS drop is not measurable from PCM alone.
No inference of privacy mute from zero-amplitude data. See official
[AudioRecord API](https://developer.android.com/reference/android/media/AudioRecord),
[AudioRecordingConfiguration API](https://developer.android.com/reference/android/media/AudioRecordingConfiguration)
and [Android input sharing policy](https://developer.android.com/media/platform/sharing-audio-input).
SDK36 local API-version table confirms Builder, four-argument short read,
getRoutedDevice and AudioDeviceInfo.getId API23; AudioRecordingMonitor
and isClientSilenced API29. Actual class disassembly confirms SDK_INT>=29
guard before the isolated Api29 observation.

## Actual no-device proof

Mac ARM64, pinned Android SDK36/NDK28.2.13676358, JDK21.0.12,
Kotlin Toolchain0.15.0/Kotlin2.5.0. External network denied; no new
dependencies, models, installations or downloaded corpus. Local loopback
allowed only for Gradle locking. No ADB/AVD/device/permission/GUI.

- Actual `scripts/test-project.py -p android -m tinyasr-audio
  --include-classes=tinyasr.audio.AndroidCaptureBackendTest`: 4/4 actual
  Android host JVM tests, no skips. Injected fake driver only: unarmed/
  first permission dialog/late revoke no open; admitted read racing
  stop drains exact [-1,0,32767/32768,-.5,.5] samples and Released, one
  start/stop/release; cancellation during open closes late recorder once
  without start; host mute during admitted read discards PCM, typed
  Aborted(PrivacyMuted)/Released. No Android framework device API called.
- Actual `./kotlin build -m tinyasr-audio -p android` and core module
  Android build PASS. Fresh core AAR from current SDK (includes
  OwnedAudioInput added after prior stage), existing attested ARM64/x86_64
  JNI artifacts verified via existing `android-package.py aar` adapter.
  Core AAR 2281668 bytes SHA256
  `1f6fee98aaed1226c6c3de9c593208b9fd7240903e237648369c65ae6598ee85`.
  Audio AAR 269139 bytes SHA256
  `fb66744a36b7d350beee51072ff8dba87d5634ba3a2c72ee6e7b97399ed9cd0a`:
  registered pure Android AAR, only manifest and code JAR; exact minSdk23,
  no permissions/components or native lib/model/test payload.
- Source-free ordinary independent Gradle/AGP9.2.1/KGP2.5.0,
  sole `org.tinyasr.g8check:tinyasr-audio-android-local:0.0.1-g8-android`
  coordinate. Debug APK 36/36, 5964922 bytes SHA256
  `4d3325e47d25c3c3440b14d031b27605cc751ccfcb5e3ea810ed5b28f369de3e`.
  Exact embedded core JNI payloads both ABI:
  ARM64 SHA256 `b12b4feb89f348af5295f8b28d8eaa7dc91de6c4f5169d6956ebc60d254db256`
  offset1998848; x86_64 SHA256
  `aac7841095f2d5a974f276a51694ab7df900211cbab37bea1a8c6b4691a8f2f5`
  offset3768320. Existing APK verifier and `zipalign -c -P 16 -v 4`
  PASS; manifest API23/target36, no permissions/services/activity/
  launchable component, actual Android audio/OwnedAudioInput/public
  sample DEX classes, no Mac public factory/test classes. D8 emits 454
  Kotlin metadata rewrite warnings (902 D8 diagnostic lines); prior
  Kotlin2.5 metadata/minification gate remains unresolved.
- Mac JVM actual foreground gate regression 3/3; actual opt-in Mac Native
  audio producer compile/link PASS after shared gate/alias refactor, no
  new physical test; full historical Mac projection diff byte-identical.

## Reproduce local-only compile proof

Use isolated pinned caches ([testing.md](../testing.md)) and current core
native source prepared as before. After the two actual Android module
builds sharing the same build directory, stage fresh AARs:

```sh
python3 tinyasr-audio/stage-android.py \
  --build-dir <scratch/build> --output <new-scratch-repo>
```

Only local direct Android leaves (standard AAR + POM) are generated;
not full KMP publication. The core leaf uses the existing attested
relocation adapter, audio leaf exports core and current coroutines.
The stage rejects unrelated permission/component/native resources and
requires current core OwnedAudioInput. Output is exclusively installed
after all checks. Independent consumer [sample](../../spikes/android-audio-consumer/)
only: copy it to scratch, Gradle SDK view without NDK/Rust/Cargo,
explicit isolated warmed Gradle cache, network-denied:

```sh
gradle --no-daemon --offline -Duser.home=<scratch/home> \
  -Pandroid.builder.sdkDownload=false -PfixtureRepo=<new-scratch-repo> assembleDebug
```

The checked-in sample intentionally has **no** launchable component or
permission. It compiles actual SDK usage/authorization and cancellation,
not runtime or permission handling acceptance. Physical ARM64 and x86_64
capture, route/revoke/privacy-negative behavior, app identity/permission
and ASR baseline/device tests remain #19/#23. No release or API freeze.
