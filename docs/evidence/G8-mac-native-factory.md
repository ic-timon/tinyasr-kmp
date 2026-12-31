# G8 Mac ARM64 Native public foreground factory (partial)

Related #21/#22, both remain open. JVM and Native share the same
`MacMicrophoneAccess` and `createMacMicrophoneHost` public usage
(see [audio README](../../tinyasr-audio/README.md)). JVM synchronized
and Native NSLock serialize the cached host permission/focus latch and
worker-Job driver admission. No OS permission observation or activation
occurs at factory construction. A first permission grant is Ready,
not Start; actual focus loss after arming/revoke/cancel is irreversible
for the attempt. Blocking driver calls already admitted settle on return.
No auto-resume/retry, recording destination or new permission policy.

The regular root/Native data-plane module stays buildable without
miniaudio. Its factory reports Unsupported; do not mix that artifact with
the following actual opt-in Native audio package. The opt-in producer
builds the actual shared audio source against the staged core leaf,
replaces only the explicit unsupported Native binding, and registers the
actual C interop with a separate narrow Amper plugin. The consumer uses
only the audio leaf coordinate and its transitive core leaf, no producer
source, friend access, Rust/Cargo, JNI or Java runtime.

## Explicit local build/stage (no acquisition or publication)

Use existing pinned Toolchain caches and the authorized pinned miniaudio
source directory from [the dependency lock](../../tinyasr-audio/desktop/miniaudio-candidate.lock.json).
Stage the actual attested core Native KLIBs with
[stage-native.py](../../spikes/g2-07-public-native/README.md) into a new
scratch Maven locator. Then:

```sh
python3 tinyasr-audio/native-macos/prepare.py \
  --miniaudio <verified-source> --output <scratch/producer>
# In <scratch/producer>, with isolated user.home and -Dmaven.repo.local=<core-repo>:
./kotlin build -m audio -p macosArm64 --build-dir=<scratch/build>
# Back in the original repo:
python3 tinyasr-audio/native-macos/stage-native.py \
  --main <scratch/build/tasks/_audio_compileMacosArm64Debug/audio.klib> \
  --interop <scratch/build/generated/audio/macosArm64/cinterop/audio-cinterop-capture.klib> \
  --miniaudio <verified-source> --core-repo <core-repo> --repo <new-final-repo>
```

Both stages verify exact upstream size/SHA256/Git blob, and the same
pinned Mac compiler flags/CoreAudio-only/private no-device-wide-write
adapter as JVM. Four expected arm64 archive members, C ABI1 symbols and
no JNI; fake C ring functions are excluded from the generated cinterop
declarations. An independent fresh static build precedes KLIB staging:
the cinterop's embedded archive must match exact digest and size, not an
editable receipt. Apple ar initial archives had byte-identical member and
TOC payloads but differing wall-clock header dates; `ZERO_AR_DATE=1`
makes fresh local builds identical. The locator regenerates existing
attestation-checked core metadata, verifies exact target/compiler/interop
dependency/governing archive, stages local licenses (SDK Apache-2.0;
miniaudio MIT-0, original license and both copyright notices), then
publishes only the new scratch directory by exclusive rename. This is
trusted local build provenance, not an external publisher attestation,
formal Maven publication or SDK release.

## Actual no-device evidence

Mac ARM64 27.2.1 (26B131), Xcode 27.2 (27B52), Kotlin Toolchain 0.15.0 /
Kotlin Native 2.5.0, pinned build JDK. The native executable has no JVM
runtime requirement. Existing approved miniaudio0.11.26 commit
`877ea4a7c2601c7b0f2a44e83dfac42e6470fea6`. External network denied.
No new downloads or hardware.

- Actual ordinary default Native audio module build PASS without
  miniaudio, opt-in actual Native producer build/link PASS; 56/56 existing
  synthetic Native audio lifecycle/DSP/WAV tests pass. Native debug-cache
  symbol warnings observed during linking, no test or link failure.
- Static archive (actual producer plus two independently fresh
  recompilations) 382064 bytes, SHA256
  `882720c1f6b0ef12def4f187c4bf37e4e36230273dac5127c854ff876436acaf`.
  Main KLIB 161521 bytes SHA256
  `7e9010b5407a2d0ae2623bde54c9c1e1947f3b39616b6649bd61dab27491ea81`;
  actual cinterop KLIB 148677 bytes SHA256
  `0dbf5fa2682d2d6d4ae37d935470d0a0ff7975e32dfddb3733d6de3fe2365df3`.
  Final atomic locator byte-identical to the actually consumed locator.
- Ordinary scratch Native app with sole dependency
  `org.tinyasr.g8check:tinyasr-audio-macosarm64:0.0.1-g8-native`
  using final local repository. Copy
  `spikes/g8-public-mac-native/Usage.kt` as `src/Main.kt`,
  product `macos/app`, `mavenLocal` with private scratch repository
  and existing `TINYASR_PUBLIC_FIXTURES`, then
  `./kotlin run -m app -p macosArm64`. PASS public factory
  denied/unarmed/foreground-lost paths and actual ordinary recognition of
  the existing finite English fixture. The producer archive/header
  directory was moved aside (retained scratch only) before consumer
  link to prove embedded archive consumption, not absolute producer paths.
  Actual ARM64 app kexe SHA256
  `249b1a447064f421aabb427df9db423a751a7515b4da9a6c280bead31c23b16b`.
- Separate deliberate internal C ABI probe with
  `spikes/g8-public-mac-native/LinkOnly.kt` as `src/Main.kt` in a
  second same-coordinate `macos/app`: version1 and stale token0 PASS.
  Kexe SHA256
  `7436e381a479d32e73e4d3300c59154a2aa798e90afca4eb045613f4a58ac186`.
  Both executables link only system libraries/frameworks, no JVM/JNI or
  optional dynamic audio library. No prepare/start or OS device calls.
- JVM shared-gate regression actual 60/60 including cancellation before
  driver admission. New staged JVM JAR 329926 bytes SHA256
  `6f14b729f13ca7770d0397e0b2e11ca7c2a4e3cc019caa18f7c1e68c4e721ca7`,
  same verified 166736-byte dylib SHA256
  `08a39eb1dd99c32880e5cc1376e8c565ed5bf99fd25e7642b8f90f4f28feb5b3`.
  Source-free public factory + real PCM and separate private ABI1 stale
  token loader both PASS. Full historical Mac projection `diff -qr`
  against previous main empty.

These are actual no-device artifact/SDK tests. A real signed Native
host identity with physical capture, actual privacy-negative tests,
and additional platforms remain open. No GUI/capture app launch, real
permission/device query, microphone, private audio, recording file,
system-config mutation, publication, or API freeze.
