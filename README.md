# TinyASR KMP

A Kotlin Multiplatform SDK in development for the on-device
[TinyASR](https://github.com/dkaraush/tinyasr) speech recognition engine.

**Status: G3 public ASR development.** G0 foundation and G1 common
contract gates are complete. Actual independent public JVM and Native
consumers on macOS ARM64 have exercised offline transcription, streaming,
ModelStore, language detection and Auto. The Android public adapter and ordinary Kotlin APK build are prepared;
actual Android runtime and other targets, production packaging/release gates
remain in progress. No package is published.

Local SDK examples: [ModelStore](spikes/g3-01-model-store/README.md),
[Auto language](spikes/g3-04-auto/README.md), and
[task context / optional TinyPar](spikes/g3-05-context/README.md),
[Android compile-only sample](spikes/android-public-consumer/README.md).
The optional [audio module](tinyasr-audio/README.md) now compiles against
the real core SDK; macOS ARM64 JVM and opt-in Native share the foreground
host factory and locally staged native artifacts, with new physical
acceptance pending. Android optional audio is implemented and has a
source-free compile-only APK; real device capture is not yet accepted.

## Build the foundation

Use the checked-in Kotlin Toolchain 0.15.0 wrapper (Amper standalone), JDK 21,
and host tooling from [toolchain.lock.json](toolchain.lock.json). On macOS
with the validated Android SDK/Xcode prerequisites already installed:

    export JAVA_HOME="$(/usr/libexec/java_home -v 21)"
    ./kotlin --version
    python3 native-build/build.py prepare --source /path/to/pinned-checkout
    ./kotlin build
    python3 scripts/test-project.py -p jvm -p macosArm64
    ./kotlin do checkBootstrap -m tinyasr-kmp
    ./kotlin do nativeAndroidArm64 -m tinyasr-kmp
    ./kotlin do nativeAndroidX64 -m tinyasr-kmp

See [native build setup](native-build/README.md) for the explicit source
pin, Rust/NDK prerequisites and cache verification; [testing and setup](docs/testing.md)
for isolated runs and fixture checks. [JNI bridge checks](native-build/jni/README.md)
require explicit local verified model inputs and a scratch-linked library;
the independent Mac samples use actual locally staged SDK artifacts with automatic loading.
[Native internal artifact check](spikes/g2-04-consumer/README.md) uses a
scratch local repository and explicit test-only compiler friend access,
not a public SDK consumer.
The configured core targets are JVM, Android, macOS ARM64, iOS ARM64
(device and simulator) and WasmJS. iOS compile/link needs the exact pinned
[Apple mobile toolchain and dependency leaves](docs/evidence/G4-01-ios-public.md).
This is a compilation scaffold, not a supported-platform claim:
[platform matrix](docs/platform-matrix.md). Windows wrapper is pinned, but
Windows/Linux hosts and iOS actual simulator/physical inference remain
unverified.

## Planned scope

- Offline transcription and streaming recognition with a task-oriented,
  coroutine-friendly Kotlin API.
- Android and iOS, JVM desktop (macOS, Linux, Windows), selected
  Kotlin/Native targets and browser via Rust Wasm + Worker. Every stable
  target requires real inference and an independent SDK consumer.
- Optional tinyasr-audio microphone capture and explicit WAV output;
  core recognition never requires microphone permission.
- Single Kotlin Toolchain build system; approved narrow Android and Web
  packaging adapters ([ADR-0001](docs/adr/0001-amper-packaging-adapters.md)).
  No Gradle library build or production publishing path.

## Progress and contributions

- [Technical plan and acceptance criteria](docs/plan.md)
- [Roadmap and release gates](ROADMAP.md)
- [Engineering status](docs/status.md)
- [Milestones](https://github.com/ic-timon/tinyasr-kmp/milestones) and
  [issue backlog](https://github.com/ic-timon/tinyasr-kmp/issues)
- [Execution and evidence protocol](CONTRIBUTING.md)

## License

Original TinyASR KMP project code: [Apache-2.0](LICENSE).
[NOTICE](NOTICE), [upstream inventory](docs/third-party/NOTICE.md), and
[fixture NOTICE](tests/fixtures/NOTICE.md) record separate third-party
terms and attributions, including CC BY 4.0 speech and CC BY-SA 4.0
references. The SDK license does not relicense those files or model inputs.
No model weights or production native artifacts are distributed here.
