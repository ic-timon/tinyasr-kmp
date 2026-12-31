# Mac ARM64 core alpha.1 local Maven candidate (Related #25/#41/#46)

Maintainer explicitly approved **io.github.ic-timon:tinyasr-kmp:0.1.0-alpha.1**
for local building, not namespace ownership or public release. Real Kotlin
Toolchain 0.15/Kotlin2.5 producer publication to a new explicit scratch
MavenLocal; core only, JVM and macosArm64, no model weights/audio or other
target payload. No fabricated metadata and no modifications to the normal
project or wider target declarations.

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
