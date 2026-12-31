# Development and verification

## Prerequisites

The source of truth is [toolchain.lock.json](../toolchain.lock.json):
Kotlin Toolchain 0.15.0 (official generated wrappers, pinned archive
SHA-256), Kotlin 2.5.0, JDK 21 (actual Temurin 21.0.12), macOS arm64/Xcode
27.2, Android SDK Platform 36/build-tools 36.0.0. Rust/Cargo, NDK, Node,
and consumer tooling versions are the observed G0 pins. G2-01 now uses
the actual pinned Rust/Cargo, Python, Xcode and NDK for native tasks.
See [native build setup](../native-build/README.md), including explicit
source preparation and target installation; no implicit network in native build.
No dependency on a second library build system.

Use existing installations, and resolve missing prerequisites explicitly;
do not install or mutate global SDKs as part of a test. First wrapper
invocation downloads and verifies the pinned distribution, then Toolchain
provisions its compiler dependencies. Windows batch launcher is generated
by the same pinned version but has not been run on Windows.

## Build and test

Historical evidence and receipts retain their original commit and bytes.
For an exact historical reproduction, check out the cited reviewed PR
head/merge commit and use its corresponding isolated inputs; do not use
a pre-normalization artifact with the current Kotlin package.
Current executable samples and generators use
`io.github.ictimon.tinyasr`; rebuild matching dependencies in fresh
private staging. Native C names, resource names and model pins are unchanged.

For separate CI commonTest, compile, artifact checks and explicit actual
inference, see [rolling CI matrix](ci-matrix.md). A hosted common-test pass
or a local Mac artifact does not establish another host's actual inference.
For v0.1, the owner-approved [fixed local Mac ARM64 acceptance baseline](evidence/G6-01.md#owner-approved-v01-local-mac-baseline)
uses exact macOS 27.2.1 (26B131), existing locked tools and strict
compile/archive attestation/artifact/real inference criteria. The
hosted Mac integration is a separate follow-up, still blocked:
automatic compile-only runs failed native input-key admission; see
[diagnostic evidence](evidence/G6-01-hosted-archive-diagnostic.md).
Do not mark hosted CI passed or change other platform, independent
public consumption or audio/privacy gates based on this local evidence.

    export JAVA_HOME="$(/usr/libexec/java_home -v 21)"
    export ANDROID_HOME="${ANDROID_HOME:-$HOME/Library/Android/sdk}"
    export ANDROID_SDK_ROOT="$ANDROID_HOME"
    # Choose an explicit trusted isolated cache before invoking the vendor wrapper.
    export KOTLIN_CLI_BOOTSTRAP_CACHE_DIR="$(pwd -P)/.test-cache/kotlin-bootstrap"
    python3 scripts/verify-toolchain-lock.py
    ./kotlin --version
    ./kotlin show modules
    ./kotlin do checkBootstrap -m tinyasr-kmp
    python3 native-build/build.py prepare --source /path/to/pinned-checkout
    ./kotlin build
    ./kotlin do nativeAndroidArm64 -m tinyasr-kmp
    ./kotlin do nativeAndroidX64 -m tinyasr-kmp
    python3 scripts/test-project.py -p jvm -p macosArm64

Use the repository test entry rather than a bare Toolchain test command.
The default runs only JVM tests; pass explicit platform flags for other
targets. The entry's `-h` / `--help` is local and creates no caches,
starts no process and downloads nothing. Test invocations override PLAYWRIGHT_BROWSERS_PATH with the
repository-local ignored .test-cache/playwright path and sets
PLAYWRIGHT_SKIP_BROWSER_GC=1, plus local npm/XDG caches. Never use a shared
or personal browser profile/cache for Web tests. The test entry also
sets `KOTLIN_CLI_BOOTSTRAP_CACHE_DIR` to ignored
`.test-cache/kotlin-bootstrap` when absent or empty; an explicit absolute,
independently selected isolated cache may reuse pinned toolchain
bytes and is preserved, never deleted. Cache paths/ancestors must not
be symlink/junctions (macOS system /tmp and /var aliases excepted).
Conventional user-default bootstrap locations (effective HOME and POSIX
account home), their resolved physical aliases and parents/children are
refused for both implicit and explicit cache selection, including a
dangling user-default alias to the not-yet-created project cache. On
Darwin compare canonical Unicode and case spellings, plus
existing filesystem identities; unresolved cycle or metadata errors fail
closed. Explicit path resolution uses pinned Python 3.14. This checks paths within a trusted exclusive workspace,
not malicious mutation or the contents of a supplied cache. The official wrapper
remains unmodified. Windows entry is not yet host-tested.

    python3 -m unittest discover -s scripts -p 'test_test_project.py'

The internal bootstrap test verifies shared code reaches the real target
actual declaration. G2-01 macOS Native test also calls pinned C API
`tinyasr_version()` through registered static cinterop (no model or
recognition). Android host-only unit tests use the mockable platform JAR;
the separately invoked native Android tasks build and link-check static
archives, not an Android recognizer/runtime package.
Wasm test sources compile; actual Wasm unit runtime is not verified. None
of these bootstrap tests are ASR runtime tests. G2-02 adds explicit
[actual JNI bridge smoke](../native-build/jni/README.md) with verified
local models and a manually linked scratch library; its native tests
are opt-in, not automatically claimed in model-free host suites. G2-04
adds model-free Native boundary tests and an [internal independent Native
artifact check](../spikes/g2-04-consumer/README.md): scratch-only local
publication and compiler friend access to the actual KLIB, never a normal
public SDK consumer claim. G2-03 adds actual JVM macOS ARM64 packaged
resource loading and [independent CLI artifact verification](../spikes/g2-03-consumer/README.md)
using a test-only compiler friend path. Unit tests cover bounded manifest,
extraction, digest/Mach-O, trusted POSIX ancestry, permission and concurrent isolated paths;
the standalone app tests real packaged inference and LID, resource
shadowing, corrupt artifacts, unsafe temp ancestry, concurrent load and separate classloaders.
Do not substitute a manual dylib path for this gate. G2-05 now builds both
actual Android JNI ABI resources; use the explicit
[unsigned AAR adapter and independent AGP consumer](../spikes/g2-05-android-consumer/README.md).
The raw Toolchain AAR still nests libraries in the code JAR and is not
the consumable output. Host tests verify Android loader admission
without executing Android JNI. AGP debug package proof includes D8
Kotlin metadata warnings; do not infer real device or minified consumer
compatibility.

For an isolated clean run:

    work="$(mktemp -d /tmp/tinyasr-build.XXXXXX)"
    export KOTLIN_CLI_BOOTSTRAP_CACHE_DIR="$work/bootstrap"
    # Prepare .native-input/source in the checkout first (see native build setup).
    ./kotlin do checkBootstrap -m tinyasr-kmp --build-dir="$work/build"
    ./kotlin build --build-dir="$work/build"
    python3 scripts/test-project.py -p jvm -p macosArm64 --build-dir="$work/build"

Specify KOTLIN_CLI_BOOTSTRAP_CACHE_DIR explicitly for raw vendor-wrapper
commands (including its own help/version); the safe test entry supplies
a default isolated path, not an offline guarantee if pinned bytes are absent.
KOTLIN_CLI_JAVA_OPTIONS can point user.home and MavenLocal at a disposable
directory; use the existing pinned dependency cache for warm repeats.
Toolchain may need access to query its compiler subprocesses; the observed
restricted macOS executor sysctl failure was environmental, not a compiler
failure. Do not grant broad access or change other projects.

## Offline fixture verification

Python standard library tests, from repository root:

    python3 -m unittest discover -s tests/fixtures -p 'test_*.py'
    work="$(mktemp -d /tmp/tinyasr-fixture.XXXXXX)"
    python3 tests/fixtures/prepare.py --output "$work/pcm-a"
    python3 tests/fixtures/prepare.py --output "$work/pcm-b"
    diff -qr "$work/pcm-a" "$work/pcm-b"

Actual model metadata probe instructions are in [fixture README](../tests/fixtures/README.md).
Model weights are not committed; verify exact cached bytes and source lock.
G1 performs actual recognition. No microphone is needed for the tests.

## Packaging experiments

The separate [G0-03 fixture](../spikes/g0-03/README.md) verifies native
and publication paths; it is **not a production module**. Its adapter tests:

    (cd spikes/g0-03 && python3 -m unittest test_adapters -v)

Use the fixture README's actual two-local-publication regression for the
complete graph/manifest/atomic merge proof. Review [ADR-0001](adr/0001-amper-packaging-adapters.md)
before implementing real G2/G5 packaging. Do not use the fixture's stub
adapter on actual SDK artifacts. No publication/tag or private audio allowed.

For every ticket record exact command, host/OS/arch, selected toolchain
versions, input/fixture and output hashes where applicable, actual result
and unsupported/untested scope in docs/evidence/. See
[CONTRIBUTING](../CONTRIBUTING.md).
