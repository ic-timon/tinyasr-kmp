# Local macOS ARM64 public JVM sample

This is an ordinary public SDK caller, not a friend-module test. It uses the
approved task facade with a local, already-decoded model pack, then exercises
FILE, LIVE, bounded chunks, cancellation, reuse and close. No microphone,
download or implicit model search. Until G3, use explicit language and the
provisional model roles `asr`, `vad`, optionally `paragraph`; paths must be
absolute readable local files. This sample omits the optional lid role; see
[public TinyLID](../g3-03-lid/README.md). Auto, cache-budget policy and arbitrary
custom AudioInput implementations are not yet supported. Use the public PcmSource
factories for arrays or Flow. See the [Native sample](../g2-07-public-native/README.md) for the separate
macOS ARM64 actual. Android/Wasm public runtime remains unimplemented.

From the SDK checkout, with the pinned local toolchain and prepared source
as described in the build guide, build only the JVM target into an isolated
scratch directory:

```sh
python3 native-build/build.py prepare --source "$PINNED_SOURCE"
./kotlin --shared-cache-dir="$ISOLATED_KOTLIN_CACHE" build -m tinyasr-kmp -p jvm --build-dir="$SCRATCH/build"
python3 spikes/g2-07-public-jvm/stage-jvm.py --build-dir "$SCRATCH/build" --repo "$SCRATCH/maven"
cp -R spikes/g2-07-public-jvm "$SCRATCH/amper-consumer"
cp kotlin "$SCRATCH/amper-consumer/kotlin"
cp -R spikes/g2-07-public-jvm "$SCRATCH/gradle-consumer"
```

Use an existing verified fixture root (`models-粵語🙂` containing the decoded
English model, VAD, paragraph model; `pcm/en.f32le` containing 16k mono F32LE).
Set `TINYASR_PUBLIC_FIXTURES` to its absolute path. Use an explicitly isolated
bootstrap, dependency and Gradle cache, pinned Java 21 and an offline network
boundary when using pre-populated dependencies. Do not point at global MavenLocal.
For the independent Amper sample:

```sh
cd "$SCRATCH/amper-consumer"
export KOTLIN_CLI_JAVA_OPTIONS="-Duser.home=$SCRATCH/consumer-home -Dmaven.repo.local=$SCRATCH/maven"
./kotlin --shared-cache-dir="$ISOLATED_KOTLIN_CACHE" run -m app -p jvm --build-dir="$SCRATCH/amper-build"
```

For independent Gradle 9.8.0 / Kotlin 2.5.0:

```sh
cd "$SCRATCH/gradle-consumer"
gradle --no-daemon --offline -Duser.home="$SCRATCH/gradle-home" \
  -Porg.gradle.java.installations.auto-download=false \
  -Porg.gradle.java.installations.auto-detect=false \
  -Porg.gradle.java.installations.paths="$JAVA_HOME" \
  -PfixtureRepo="$SCRATCH/maven" run
```

These consumers need no Rust, Cargo, NDK, producer source or friend flags.
The staging helper verifies the actual production JAR/native resource/archive
and writes a local JVM-only Maven locator with its runtime dependencies.
The coordinate is deliberately test-only; this is not root multiplatform
metadata, MavenLocal publication, release or SDK distribution.
