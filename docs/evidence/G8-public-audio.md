# G8 incremental: actual optional audio→ASR integration

Related #21 / #22; both remain open. The common scoped capture and bounded
data plane now compile as the optional `tinyasr-audio` JVM/macOS ARM64
module against real `tinyasr-kmp`. No reverse dependency, hardware factory,
automatic permission request, recording destination, model acquisition or
publication. The archived G8 desktop proposal graph is retained separately;
its projected lifecycle, data-plane and test bytes match the previous committed
version. The source itself now lives only in the actual optional module.

`OwnedAudioInput` is a provisional adapter SPI: a stable canonical SDK
`PcmSource.singleUse` is shared across the microphone's direct PCM and
recognition paths. The real core consumes its existing source-owned claim
before creating a recognition session. Unsupported generic inputs and
noncanonical or replayable owned sources fail explicitly. Neither new
wrapper per task nor global identity registry is used. This relies on
the adapter honoring the stable source contract, not recognition of
arbitrary user Flow identities.

## Actual verification

macOS ARM64 27.2.1 (26B131), Xcode 27.2 (27B52), Rust 1.98.0,
Kotlin Toolchain 0.15.0 / Kotlin 2.5.0, JDK 21/25 pinned as in testing.md.
All builds and tests used disposable project scratch, known pinned
isolated caches, and external network denied.

- `./kotlin build -m tinyasr-audio -p jvm --build-dir=<scratch>` and
  `./kotlin build -m tinyasr-kmp -p jvm --build-dir=<scratch>`: PASS.
- `python3 scripts/test-project.py -p jvm -m tinyasr-audio`: 57/57,
  zero skipped. `-p macosArm64 -m tinyasr-audio`: 56 passed, zero failures
  (one JVM-only scratch WAV test excluded). Existing fake permission,
  release/cancel, ring, resampler and WAV regressions run against
  actual core PCM types.
- `python3 scripts/test-project.py -p jvm -m tinyasr-kmp
  --include-classes=tinyasr.PublicInputTest`: 3/3, including same source
  identity/claim and invalid ownership format/replayability.
- `spikes/g2-07-public-jvm/stage-jvm.py`: actual isolated local JAR
  SHA-256 `a17e5e0076b8f0d4596f1d4c819697de768f2505740f4fb124df7dc33a3ee6e6`,
  1,400,730 bytes; existing independently attested archive key
  `4983302686c9ab909dc575eb02e161470801a9e4c30cb56c2f4c942f1c925999`,
  dylib SHA-256
  `eef60c4e5084a8d1443069e2985bfc157b0a8415fc0abcf4697f5e031fafd216`.
  The existing source-free core-only JVM public sample (no audio module)
  passed FILE/LIVE/chunks/cancel/reuse/close/self-close/external-close.
- Actual integration test below: 1/1, no skips, 3.79s observed. The
  approved existing English public fixture (120640 float frames;
  SHA-256 `06cc04ae48489b7b21000a2c3bfb6f21d687757791824dd16a5288998aaeed3f`)
  is fed as 701-frame blocks into the real bounded mono ring, captured
  in 137-frame worker chunks; explicit stop/drain. Direct
  `recognize(mic, Language.auto())` produces exactly the same confirmed
  timed units/language/terminal completion as ordinary Auto PCM.
  Both concurrent duplicate direct PCM and duplicate recognize attempts
  reject without disturbing the first recognizer. Capture outcome is
  Delivered(120640), release Released, the same real ASR remains reusable.
  Tests use only existing pinned model/fixture bytes; no real capture.

## Reproduce the actual integration without a device

Use the existing validated setup (explicit tool/cache paths, no default
browser cache, and existing authorized fixture directory described in the
[public JVM sample](../../spikes/g2-07-public-jvm/README.md)). After the
fresh production core JVM build, stage the JAR in a new scratch Maven
folder with `stage-jvm.py --build-dir <build> --repo <scratch/repo>`.

Create another empty scratch project with `modules: [audio]`, copy the
official wrapper, `scripts/test-project.py`, the exact optional audio
module `src`, `test`, `test@jvm`, and `module.yaml` into it. In that
scratch module only, set platforms to JVM and replace the core project
dependency with the artifact coordinate as follows:

```yaml
repositories:
  - url: mavenLocal
dependencies:
  - org.tinyasr.g2check:tinyasr-kmp-jvm:0.0.1-g2-07: exported
  - org.jetbrains.kotlinx:kotlinx-coroutines-core:1.10.2: exported
```

Copy `spikes/g8-public-audio/RecognitionTest.kt` into the scratch audio
module's `test@jvm`; no other producer/core source or friend dependency.
Use `KOTLIN_CLI_JAVA_OPTIONS` with private user.home and that scratch
`-Dmaven.repo.local`, preserved pinned Toolchain caches,
`TINYASR_PUBLIC_FIXTURES` pointing to the existing fixture root, unset
Rust/Cargo/NDK paths, and run network-denied:

```sh
python3 scripts/test-project.py -p jvm -m audio \
  --include-classes=tinyasr.audio.PublicRecognitionTest --build-dir=<scratch/build>
```

This is a real public **core** JAR and actual audio module source with an
injected test-only host; it does not assert an independently published
audio artifact or actual hardware factory. Mac Native common tests
passed; actual combined real ASR+capture proof here is JVM only.
Previously separately observed Mac hardware aggregate tests, denied/revoked
physical tests, Android/iOS/Web, and Linux/Windows remain distinct gates.
