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
binaries/sysroots are external inputs. The archive build key covers exact
source + generated lock + upstream/toolchain lock bytes, builder, Rust
version/compiler and target stdlib file hashes, native target, ABI v10,
explicit build flags and Android API 23. Rust source, scratch and both
lexical and canonical installed sysroot paths are remapped to fixed names;
archives must be byte-identical across byte-identical compiler clones at
different roots, and the builder rejects embedded build/sysroot paths.

The separate `archive-attestations.json` fixes expected size and SHA-256
for exact keys independently rebuilt on the validated host. New candidate
records are subject to independent review before acceptance.
It is not an input *to the archive key* (that would create a digest cycle)
and is a declared Amper input. For a known key, cached **and freshly built**
archive must match the trusted expected digest before native symbol parser,
linking or executing ABI probe. A writable adjacent cache manifest may
record metadata but never serves as its own provenance. For an unknown key,
fresh trusted local compilation is allowed; normal build with existing
output must independently rebuild and compare exact archive bytes before
use, and `--verify-only` rejects an unattested key. A new approved key/digest
requires independent clean rebuild proof and review; do not generate a
trusted record from an existing cache manifest or simply edit a record to
make an unexpected digest pass.

Use a trusted reviewed repo/builder/attestation and installed toolchain
inside a locally exclusive working directory; do not consume untrusted
shared/remote artifact caches or claim protection against someone who can
modify the trusted repository/compilers or race files after verification.
Cache hit still verifies exact file set/hash, every archive machine and
39 exact native C function exports, and performs a fresh link/ABI probe.
Rust-private symbols can coexist; two `tinylid_alloc/dealloc` exports are
wasm-only. The native symbol reader ignores embedded LLVM bitcode
(`--no-llvm-bc`), not machine-code symbols or link failures.

Archive identity is separate from link-probe identity. The latter records
pinned Xcode/NDK/clangs/linkers, Mac libLTO/runtime/TBD and selected header
hashes, Android API libraries and compiler builtins/libunwind hashes. It
is a concrete **non-exhaustive** installed SDK/linker fingerprint, not a
complete OS/SDK sysroot attestation. A changed probe identity rejects the
old probe result; fresh build/probe required. The actual whole-archive
link and host ABI check rerun on cache use regardless, so an old success
is never silently reused. This is scoped static archive reproducibility
on the validated host, not general hermetic SDK or release proof.

Cargo resolves exactly one pinned crate, no external packages; isolated
`CARGO_HOME`, HOME and target directory, explicit release/c-api/locked/offline
flags, no inherited Cargo/Rust wrapper/flag overrides. Reject `.cargo/config`
or `.cargo/config.toml` in source ancestors without reading those files. Build and probe in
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
    # Optional independent clone root for the clean rebuild portion:
    python3 native-build/check-artifacts.py --build-dir /path/to/build --second-toolchain /path/to/byte-identical-clone

See [G2-01 evidence](../docs/evidence/G2-01.md) for measured outputs.

## JVM resource producer (G2-03)

The tinyasr-build packageJvm task is registered only on the JVM fragment
and uses the exact attested nativeMacArm64 output. The narrow
jvm-package.py adapter runs production JNI link checks, verifies the
arm64 dylib's exact system dependencies and linker-created ad-hoc
signature (not publisher identity), stages the two resources and
installs them atomically without overwriting an existing destination.
Debug symbol stripping and a fixed install name remove link-path
variation; successive builds compare the exact expected tree and
bytes. An existing wrong or damaged resource output causes failure, not
reuse. Run the actual pinned ./kotlin build; the normal publication
resource task is registered, but production publishing remains disabled.
See [native runtime contract](../docs/native-transport.md#jvm-macos-arm64-runtime-g2-03)
and [evidence](../docs/evidence/G2-03.md).

## Android resource and unsigned AAR stage (G2-05)

The actual Amper task packageAndroid links both attested nativeAndroidArm64
and nativeAndroidX64 outputs through production JNI link (API23 target,
12 exports, SONAME libtinyasr-jni.so, stripped production binary, system
dependency closure and 16 KiB ELF segment alignment). Registered
Android-only generated resources are **intermediate** because Toolchain
0.15 still nests them in its code JAR.

Use the explicit [AAR/local Maven adapter instructions](../spikes/g2-05-android-consumer/README.md)
to obtain the final unsigned artifact. The adapter re-links attested
archives, verifies actual generated and raw native bytes, accepts only
the designated raw AAR shape, rejects signed/encrypted/duplicate/foreign
entries, relocates exactly two JNI paths and adds narrow JNI consumer
rules. The optional local repository stage checks actual release AAR
bytes, independently specified 5-coordinate metadata graph including all
API/runtime redirects, POM identity/model/license, exactly one direct Gradle metadata marker and
exact unqualified POM fallback dependencies at all coordinates,
unprefixed element QNames in the producer default Maven namespace
(pinned Gradle reader compatibility), and file digests; preserves unaffected payloads, regenerates affected AAR
reference metadata and all final checksums; installs an atomic exclusive
destination. A raw AAR is not final. Never mutate a signed or published
artifact. This is one locally exclusive trusted producer, not the G4/G6
cross-host release aggregation gate.
