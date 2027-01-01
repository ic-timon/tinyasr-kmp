# Android public SDK sample (compile/package proof only)

Normal Kotlin Android app, consuming the final local root SDK coordinate from
[G2-05 staged AAR](../g2-05-android-consumer/README.md), not a producer
module, friend module, manually compiled harness or direct JNI caller.
AGP 9.2.1 built-in Kotlin with pinned KGP 2.5.0, Gradle 9.8.0, minSdk23.
The SDK exports its existing coroutines 1.10.2 dependency on the public
Flow API compile classpath; the consumer needs only the SDK coordinate.
No new dependency version or secondary SDK build.

The Android actual adapter connects the common task API to the packaged
JNI loader, local ModelStore, optional LID/TinyPar, Auto/context and
explicit host-transport gzip installs. ModelStore takes a physically
resolved host-owned private directory, e.g. a dedicated directory under
`context.filesDir.canonicalFile`. Android OS permission/SAF URI resolution
belongs to the app; supply authorized local files/bytes, not URI strings
or broad storage access. It never prompts for permissions, opens the mic,
downloads models implicitly or changes system settings.

```kotlin
withTinyAsr(installedModel) { asr ->
    val result = asr.transcribe(PcmSource.fromSamples(pcm), Language.auto())
    val live = asr.recognize(PcmSource.fromSamples(pcm), Language.English).last()
}
```

## Build (no device)

Use the exact existing isolated publish, adapter and SDK-view commands
in [G2-05](../g2-05-android-consumer/README.md) on the latest source.
Copy this independent sample alone, not any producer source/build,
into scratch; ordinary Gradle offline build:

```sh
gradle --no-daemon --offline -Duser.home="$SCRATCH/consumer-home" \
  -Pandroid.builder.sdkDownload=false -PfixtureRepo="$SCRATCH/final" assembleDebug
```

Use the isolated SDK view without NDK/Rust/Cargo and the prior warmed
Gradle cache; no external network. Apply the existing AAR/APK verifier
and `zipalign -c -P 16 -v 4`; inspect permissions and DEX.
See [actual compile/package evidence](../../docs/evidence/Android-public-adapter.md).
Kotlin metadata rewriting warnings remain unresolved for production
minification/runtime compatibility. No support or release promise.

## Future separately authorized runtime

Do **not** install, launch, stage onto, discover or access any physical
device/AVD as part of compile proof. Actual ARM64 physical and x86_64
runtime are pending #19/#22 and the existing [device-only guarded
operator plan](../g2-06-android-runtime/PHYSICAL.md); use a dedicated
explicitly authorized target, not a personal handset.

For that future test, the host must supply the already locked public fixture
files to this sample's private `filesDir/tinyasr-input/` using an approved
explicit-target staging procedure: `en-es-it-pt.tzf`, `silero_vad.onnx`,
`tinylid.bin`, `en.f32le`. The sample verifies model sizes/SHA through
ModelStore and PCM SHA before use. Subsequent runs reopen the verified
installed revision; only a missing revision attempts exclusive install,
never repair or overwrite existing data. No assets bundled. Only after host
staging and user confirmation, open the sample and click **Run offline
fixture**; expect successful local FILE/LIVE and Auto matching FILE
units, or typed non-completion. No automatic start, mic/network/storage
permission, raw audio logs or writes to external storage. Scope cancellation
on Activity destruction releases owned work. Real output and device
negative tests still require separate actual runtime evidence.

A separate [ordinary minified package proof](../android-minified-consumer/README.md)
now records actual R8 optimized/obfuscated unsigned APK and retained
JNI ABI declarations; full offline lint assembly failed due uncached
lint tooling, Kotlin metadata warnings and actual minified runtime
remain open. This is not an Android release acceptance.
