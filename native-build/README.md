# Pinned native build (G2-01)

The production library uses the pinned Kotlin Toolchain 0.15.0 plugin,
not Gradle. This directory is its offline Rust static C ABI build action.
No native binaries, upstream checkout, model weights, JNI wrappers, SDK
packages or release metadata are committed.

## Developer setup (macOS arm64 host)

Use the existing versions in `toolchain.lock.json`: Python 3.14.7,
Rust/Cargo 1.98.0, Xcode 27.2, NDK 28.2.13676358. The Rust targets are
`aarch64-apple-darwin`, `aarch64-linux-android`, `x86_64-linux-android`.
Provision missing target components explicitly (never from the plugin).
For an isolated toolchain copy, set `TINYASR_RUST_TOOLCHAIN_DIR` to its
absolute root containing `bin/rustc`, `bin/cargo` and `lib/rustlib`.
Otherwise use the existing `rustup which --toolchain 1.98.0 rustc`.
`ANDROID_NDK_HOME` points to the pinned NDK. Existing installs are read-only.

Acquire a sparse pinned source checkout in a separate directory if not
already available (this explicit setup uses network; no model folders):

    upstream=$(mktemp -d /tmp/tinyasr-source.XXXXXX)
    git clone --no-checkout --filter=blob:none https://github.com/dkaraush/tinyasr.git "$upstream/checkout"
    git -C "$upstream/checkout" sparse-checkout set --no-cone /Cargo.toml /LICENSE /README.md /src/ /include/
    git -C "$upstream/checkout" checkout --detach c2e03f26442ab2e4b9e14c3919a85eede2f86d84
    python3 native-build/build.py prepare --source "$upstream/checkout"

Or pass `--source /path/to/existing/pinned-checkout`. Prepare verifies
HEAD and tree, copies only native source/header/README/license pinned
bytes, verifies generated Cargo.lock or generates it offline in isolated
scratch, and installs exact source set into ignored `.native-input/source`.
No network or model files in build/prepare. Existing prepared source is
verified and never overwritten. To change pin, prepare a fresh workspace
or explicitly remove the previous project-local prepared input yourself.

    ./kotlin do nativeMacArm64 -m tinyasr-kmp
    ./kotlin do nativeAndroidArm64 -m tinyasr-kmp
    ./kotlin do nativeAndroidX64 -m tinyasr-kmp
    ./kotlin build
    python3 scripts/test-project.py -p jvm -p macosArm64 -p android

Main Mac build automatically invokes nativeMacArm64 and the declared
`registerMacCinterop` file output; K/N test calls real `tinyasr_version()`.
JVM and Android bridge packaging tasks are later G2 gates: each real
static archive is an explicit separate Amper task **output** consumed by
future link tasks via `${tasks.<name>.action.outputDir}`. Do not package
these `.a` files as JVM resources or Android `jni` entries; only actual
linked JNI shared libraries are eligible for the approved G0 narrow
Android AAR adapter later. No implicit Android SDK/native runtime claim.
Browser target compiles Kotlin only; Wasm native build is G5.

## Cache and target contract

Each target task uses its own Toolchain `taskOutputDir/native`. The action
opts out of Amper automatic execution avoidance because installed tool
binaries/sysroots are external inputs. It calculates SHA-256 cache input
identity over source files + generated lock + upstream/toolchain lock
bytes, builder, Rust toolchain descriptor/version, actual compiler and
Rust target stdlib file hashes, native linker/toolchain identities, target,
C ABI v10, explicit flags and Android API 23. Cache hit requires exact
manifest/input/file set and hashes, every archive object member's native
architecture and all 39 exact native C function exports **plus an actual
link/ABI probe again**. Platform-private Rust symbols can coexist; the
two `tinylid_alloc/dealloc` exports are wasm-only. Native Mach-O symbol
reader ignores embedded Rust LLVM bitcode (`--no-llvm-bc`), not machine
code symbols or link failures.

Cargo resolves exactly one pinned crate, no external packages; isolated
`CARGO_HOME` and target directory, explicit release/c-api/locked/offline
flags, no inherited Cargo/Rust wrapper/flag overrides. Build and probe in
`/tmp`, stage exact archive, both headers, copy of upstream LICENSE,
manifest and macOS-only `.def` beside the new task destination. Validate
whole stage and install by exclusive atomic rename. No incomplete
requested directory if build fails. Existing wrong-key, relocated-def,
wrong-target or damaged output fails closed, is never overwritten or
accepted merely because it exists. Use a fresh `--build-dir` to rebuild
on any such failure or explicitly clean the known project outputs; cache
invalidation is intentional, not a silent stale-artifact fallback.

Mac link probe force-loads all Rust archive objects then runs actual C
`tinyasr_version() == 10`; generated definition attaches the same checked
archive to Native compilation. Android links entire archive into a
throwaway `.so` with NDK/API23, checks exported functions, ELF machine and
16 KiB PT_LOAD alignment/congruence. The probe `.so` is not retained or
packaged, and Android ABI return value/native inference isn't executed on
this Mac host. No devices or browsers needed. No supported-platform or
release claim.

Verify actual clean rebuild and negative controls (requires the three
prior native tasks to have succeeded in the indicated build directory):

    python3 -m unittest discover -s native-build -p 'test_*.py' -v
    python3 native-build/check-artifacts.py --build-dir /path/to/build

See [G2-01 evidence](../docs/evidence/G2-01.md) for measured outputs.
