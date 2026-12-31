# Local macOS ARM64 public Native sample

An ordinary Amper/Kotlin Native app using public TinyAsr task calls. Like the
[JVM sample](../g2-07-public-jvm/README.md), it opens an explicitly selected
decoded local model pack, uses an existing 16k mono float fixture, and tests
FILE, LIVE, chunks, cancellation, reuse, and close. It additionally verifies
relative, directory and missing model paths are rejected. No microphone,
implicit downloads, friend flags, or producer source dependency.

Use the existing pinned toolchain/cache setup and pinned upstream source.
Kotlin Toolchain uses Java 21 for the build plugin and its previously
verified provisioned Java 25 for Native compilation. Offline runs need the
existing isolated JDK provision state/cache as well as the compiler and
KONAN cache; if unavailable, stop rather than fetch in an offline test.
Do not use the user's default caches.

Prepare the actual library in a dedicated scratch checkout and run:

```sh
python3 native-build/build.py prepare --source "$PINNED_SOURCE"
./kotlin --shared-cache-dir="$ISOLATED_KOTLIN_CACHE" build -m tinyasr-kmp -p macosArm64 --build-dir="$SCRATCH/build"
python3 spikes/g2-07-public-native/stage-native.py \
  --main "$SCRATCH/build/tasks/_tinyasr-kmp_compileMacosArm64Debug/tinyasr-kmp.klib" \
  --interop "$SCRATCH/build/generated/tinyasr-kmp/macosArm64/cinterop/tinyasr-kmp-cinterop-tinyasr.klib" \
  --repo "$SCRATCH/maven"
cp -R spikes/g2-07-public-native "$SCRATCH/consumer"
cp kotlin "$SCRATCH/consumer/kotlin"
```

The staging helper checks the actual target/compiler manifests and the
embedded attested archive, then creates a local Native leaf locator with both
KLIBs, their digest metadata and dependencies. It is a debug artifact smoke,
not a full root KMP publication or release. The consumer requires the pinned
Kotlin Native compiler/system linker but no Rust, Cargo, NDK, producer build
path, or JNI library. Move only your scratch producer/build directories away
before consuming, as applicable. Set `TINYASR_PUBLIC_FIXTURES` to the same
verified fixture root used by the JVM sample. With the explicitly isolated
Kotlin bootstrap and Native caches and network denied for offline run:

```sh
cd "$SCRATCH/consumer"
export KOTLIN_CLI_JAVA_OPTIONS="-Duser.home=$SCRATCH/consumer-home -Dmaven.repo.local=$SCRATCH/maven"
unset TINYASR_RUST_TOOLCHAIN_DIR RUSTUP_HOME CARGO_HOME ANDROID_HOME ANDROID_NDK_HOME ANDROID_SDK_ROOT
export PATH=/opt/homebrew/bin:/usr/bin:/bin:/usr/sbin:/sbin
./kotlin --shared-cache-dir="$ISOLATED_KOTLIN_CACHE" run -m app -p macosArm64 --build-dir="$SCRATCH/consumer-build"
```

The same provisional local-path model roles, explicit language, factory PCM
input, and unsupported Auto/cache-budget/custom AudioInput restrictions apply.
This sample omits the optional lid role; see [public TinyLID](../g3-03-lid/README.md).
Android/Wasm public runtime and root artifact metadata remain outstanding.
