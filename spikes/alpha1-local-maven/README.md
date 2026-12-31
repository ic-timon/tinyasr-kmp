# Mac ARM64 core alpha.1 local Maven candidate (Related #25/#41/#46)

Maintainer explicitly approved **io.github.ic-timon:tinyasr-kmp:0.1.0-alpha.1**
for local building, not namespace ownership or public release. Real Kotlin
Toolchain 0.15/Kotlin2.5 producer publication to a new explicit scratch
MavenLocal; core only, JVM and macosArm64, no model weights/audio or other
target payload. No fabricated metadata and no modifications to the normal
project or wider target declarations.

The exact receipt and command observations below predate the namespace
migration (reproduce the old bytes only from the reviewed #129 commit
`1106059f796accda6af80b620e346797b0b8f8e4`; #130 additionally proves
relocation). Current sources now use `io.github.ictimon.tinyasr`.
Build in a new isolated repository, never overwrite or mix prior artifacts.
The attested native builder's intermediate definition is unchanged;
the generated cinterop registration normalizes only the Kotlin package.

## Reproduce private publication

Use [prepare.py](prepare.py) from a clean committed checkout. It creates
a fresh private project, narrows target configuration and generated
fragment registration, and copies the exact shared platform sources
into singleton platform fragments. The initial direct target restriction
failed on missing generated fragment; retaining singleton aliases then
failed unresolved JniBindings. The narrow projection fixes both without
editing actual implementation bytes. Use existing verified toolchain
and source, explicit isolated bootstrap/cache/home/Maven locator, offline
sandbox, no default caches (see [testing](../../docs/testing.md)).

    python3 spikes/alpha1-local-maven/prepare.py "$SCRATCH/producer"
    cd "$SCRATCH/producer"
    python3 native-build/build.py prepare --source "$PINNED_SOURCE"
    ./kotlin --shared-cache-dir="$ISOLATED_KOTLIN_CACHE" publish mavenLocal -m tinyasr-kmp --build-dir="$PRIVATE_BUILD"

Set KOTLIN_CLI_BOOTSTRAP_CACHE_DIR and KOTLIN_CLI_JAVA_OPTIONS before any
wrapper invocation, including help/version; latter sets both explicit
user.home and maven.repo.local. Existing JDK25 provision-state is needed
for Native; no new installation. [verify.py](verify.py) checks real
generated root/leaf redirects, exact variants, coordinates, file
length/checksums, POM identities, common metadata, registered JVM and
Native artifact bytes and existing strict ABI10/Mac ARM64 archive checks.
It inventories exact artifacts and separate original SDK/upstream
source license and NOTICE in a new private evidence directory:

    python3 spikes/alpha1-local-maven/verify.py --repo "$PRIVATE_MAVEN" --build "$PRIVATE_BUILD" --output "$NEW_PRIVATE_EVIDENCE"

Actual root metadata JAR 30,060 bytes, actual JVM JAR 1,468,218,
Native main KLIB 395,548, cinterop KLIB 7,429,214. Actual generated
root GMM exposes common metadata, jvmApi/jvmRuntime and macosArm64Api,
no other target redirect. The [exact local receipt](verified-local-receipt.json)
SHA256 9cea3221c34a56984cfc479ccc57b5929b4372a9c835992f726e3be606ffc4d1
records all 13 generated artifact/metadata files and notices (excludes
Maven-local bookkeeping). Both platform artifacts use actual attested
Mac archive key 4983302686c9ab909dc575eb02e161470801a9e4c30cb56c2f4c942f1c925999,
JVM dylib ABI10 and Native embedded same source archive. This is narrow
verification of trusted local producer output, not general untrusted
publication validation or publisher signature.

## Actual ordinary source-free consumption

The [Gradle KMP consumer](consumer/) declares only the root coordinate in
commonMain, not direct target leaves or explicit coroutine dependency.
No producer source/friend paths/Rust/Cargo/NDK. Use exact existing isolated
Gradle cache, pinned Kotlin/Native home and dependency repo, and set
TINYASR_PUBLIC_FIXTURES to the existing verified public PCM/model root.
External network denied, local loopback only for Gradle locks:

    gradle --no-daemon --offline -Duser.home="$PRIVATE_HOME" -PfixtureRepo="$PRIVATE_MAVEN" -PdependencyRepo="$ISOLATED_KOTLIN_CACHE/.m2.cache" -PdependencyOverlay="$PRIVATE_DEPENDENCY_OVERLAY" -Pkotlin.native.home="$PINNED_KONAN_HOME" compileCommonMainKotlinMetadata runJvmProbe linkDebugExecutableMacosArm64
    build/bin/macosArm64/debugExecutable/alpha1-root-consumer.kexe

The initial offline Gradle attempt lacked kotlin-stdlib-common:2.5.0
metadata required by atomicfu. Acquired exact official Maven Central
metadata only, 2443 bytes, from the explicit bounded approved dependency
scope, into private dependency-overlay (ordinary Maven layout). Official
SHA512 sidecars unavailable; official SHA1 checked before use:

| File | Bytes | Official SHA1 | Observed SHA256 |
|---|---:|---|---|
| kotlin-stdlib-common-2.5.0.pom | 1819 | e5e2ebddb0a711db0c7dc864df230753852a5b08 | 5c115eace44cb28b2299a5391c880563ceedf0a24f40a7513083bda00771eba9 |
| kotlin-stdlib-common-2.5.0.module | 624 | 73ac001adb9089dc573c8b55da5696522e59fb9e | b8f8dbf601d559f0f47020beef659c6994dbff2c245b4bfa36d53c146e299b58 |

Metadata redirects to existing kotlin-stdlib:2.5.0; no new binary
dependency. Then actual Gradle common metadata compilation, JVM run
and Native link/run passed. Separate ordinary Kotlin Toolchain consumers
used [JVM](jvm-consumer.module.yaml) and [Native](native-consumer.module.yaml)
module templates, only root coordinate, and the actual common Smoke.kt
plus respective platform Main.kt/NativePcm.kt from consumer/src in app/src;
explicit scratch home/local repo and isolated wrapper caches. Both
actual runs passed too. Each used finite existing licensed English PCM:

    PASS root-coordinate ABI10 FILE17 LIVE17

No new quality matrix, device, microphone, recording or model distribution.
The release gate remains separate: final namespace ownership, signed
staging, source/docs and applicable notices packaged for distribution,
reproducibility including Native cinterop metadata (compilerOpts retains
scratch include path), final release authorization and publication are
unverified; no public registry, tag or official release made.

## Relocated Native consumer: path metadata is not a runtime dependency

The reviewed local cinterop KLIB still contains two producer-specific
properties, `compilerOpts=-I"<producer build>/.../include"` and
`libraryPaths="<producer build>/.../native"`. Neither is a linker path
in the exported `linkerOpts` (only Security and CoreFoundation). Do not
strip or rewrite a compiled KLIB to hide this reproducibility issue.

A separate fresh scratch repository copied the exact #129 publication.
All 13 artifact/metadata sizes and SHA256 values matched the reviewed
receipt. The Native consumer's module and three Kotlin source files
matched the committed source-free sample byte-for-byte. The compiler,
dependencies and pinned JDK25 provisioning state were from existing
project-isolated caches, not the old producer's build or a user cache.
The former entire producer scratch directory (including original Maven
repository, build outputs and headers) was denied for reads by macOS
Seatbelt. A direct read of the old generated definition actually failed
with `Operation not permitted`. The fresh compiler/linker command logs
resolved both SDK KLIBs from the **new** Maven repository.

Reproduce using private, reviewed input paths only:

    cp -R "$PRIOR_PRIVATE_MAVEN" "$NEW_PRIVATE_MAVEN"
    # As above, check every file against verified-local-receipt.json.
    # Prepare the source-free Native consumer as above in fresh scratch.
    mkdir -p "$NEW_BUILD/incremental.state"
    cp "$VERIFIED_JDK_STATE"/jdk-* "$NEW_BUILD/incremental.state/"
    # PRIOR_SCRATCH is the physical (pwd -P) prior publication directory.
    printf '(version 1)(allow default)(deny network*)(deny file-read* (subpath "%s"))\n' "$PRIOR_SCRATCH" > "$PRIVATE_POLICY"
    # Confirm the old definition is actually denied before running.
    sandbox-exec -f "$PRIVATE_POLICY" /bin/cat "$PRIOR_DEF"
    # Expected nonzero exit; continue only after confirming access denied.
    # Set isolated bootstrap, shared cache, user.home, maven.repo.local
    # (the new repository) and TINYASR_PUBLIC_FIXTURES as above.
    sandbox-exec -f "$PRIVATE_POLICY" ./kotlin --shared-cache-dir="$ISOLATED_KOTLIN_CACHE" run -m app --build-dir="$NEW_BUILD"

The first network-denied attempt had no JDK25 state and attempted
provisioning (no permitted network); it was stopped. With existing
verified JDK25 state copied to the new build the actual ordinary
source-free Native consumer compiled, linked and ran:

    PASS root-coordinate ABI10 FILE17 LIVE17

Some pinned compiler system-cache debug-symbol warnings also appeared
(as in #129), not link or runtime failures. The JVM publication was
byte-identical and not rerun. No model or source archive download.
This verifies **consumer relocation on the existing Mac baseline**,
not a fully relocatable/reproducible producer or another host's SDK.

### Actual compiler-supported route, not yet an integrated publication

The installed Kotlin/Native 2.5.0 cinterop CLI exposes
`-compiler-option` and `-libraryPath`. A separate compiler-only
experiment copied the exact attested archive and its locked headers
into a new private directory. Its definition contained no path fields:

    headers = tinyasr.h tinylid.h
    headerFilter = tinyasr.h tinylid.h
    package = tinyasr.internal.capi
    staticLibraries = libtinyasr.a
    linkerOpts = -framework Security -framework CoreFoundation

Using the existing pinned cinterop and isolated environment (including
`JAVA_OPTS=-Duser.home=<private home>` and the same read/network deny):

    cinterop -target macos_arm64 -def "$PROBE/tinyasr.def" \
      -compiler-option "-I$PROBE/include" -libraryPath "$PROBE" \
      -Xkonan-data-dir "$KONAN_DATA_DIR" -o "$PROBE/direct.klib"

Actual generated (not edited) KLIB manifest had **neither**
`compilerOpts` nor `libraryPaths`; the header identities matched
#129, target remained macos_arm64, linker options and embedded
`libtinyasr.a` remained present. Embedded archive SHA256 was exactly
`bcff676bb9076582524c7a6eb0f85a7a6e47784d16552b9b89e4784fc8bb3e5f`.
The compiler-only KLIB SHA256 was
`f5197d69700688118ff98b97eb0d47370f30e0ad6272601a837d3db864cda485`;
its unique name was `direct`, not the published module identity.

However, inspecting the installed Toolchain 0.15.0 schema with
`javap -classpath "$TOOLCHAIN_LIB/*" org.jetbrains.amper.frontend.plugins.GeneratedCInteropDefinition`
showed only `getDefFile()` on the generated cinterop definition
(fragment is inherited from FragmentScopedOutput); no separate
compiler/library flags in that registration. The actual published
definition therefore retains its producer paths. We did not substitute
the direct KLIB, republish altered metadata, change the attested native
builder, or introduce a second build system. A future supported
Toolchain integration must pass these build-only flags separately
(or provide an equivalent relocatable registration) and independently
verify the real published outputs. Until then, local consumer relocation
is proven, but path-free publication and producer reproducibility are
still explicit release gates. No release or publication authorized.
