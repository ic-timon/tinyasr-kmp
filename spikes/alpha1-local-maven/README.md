# Mac ARM64 core alpha.1 local Maven candidate (Related #25/#41/#46)

Maintainer now explicitly approved **top.aporia.tinyasr:tinyasr-kmp:0.1.0-alpha.1**
for local building and the matching Kotlin/Android namespace, superseding
the earlier io.github.ic-timon group and io.github.ictimon.tinyasr Kotlin
package. The maintainer reports top.aporia registration; ownership has
not been independently verified and no public release was approved. Real Kotlin
Toolchain 0.15/Kotlin2.5 producer publication to a new explicit scratch
MavenLocal; core only, JVM and macosArm64, no model weights/audio or other
target payload. No fabricated metadata and no modifications to the normal
project or wider target declarations.

The exact receipt and command observations below predate the namespace
migration (reproduce the old bytes only from the reviewed #129 commit
`1106059f796accda6af80b620e346797b0b8f8e4`; #130 additionally proves
relocation). The subsequent #132 exact source/evidence is preserved at
merge `8258111fb23eb80e1c66d8afae541f32bbfd4026`. Current sources use
`top.aporia.tinyasr`; the historical receipts below are not current artifacts.
Build in a new isolated repository, never overwrite or mix prior artifacts.
The attested native builder's intermediate definition is unchanged;
the generated cinterop registration normalizes only the Kotlin package.

## Current approved top.aporia.tinyasr local candidate

From source commit `441e9a048832ff8a25a374c5adaba17437567e9a`,
the same actual Toolchain private recipe generated an entirely new
root Maven coordinate. [Exact current receipt](aporia-local-receipt.json)
SHA256 `566988bf3275e5c64828d6af7cf11101622d1bdd1d4116aed49bfc7731099087`
covers all 13 actual root/leaf artifact + metadata files and separate
notices. JVM JAR 1,479,769 bytes SHA256
`e87009cd54ff9c5b1e33259a1f204f6ea0ce21be18cd23456b077b65b9a92638`;
cinterop 7,429,377 bytes SHA256
`37bbde3512738c5736229ad6dec9cf1a40724fc2ab26cb1da99d3b2d066facb2`.
The actual manifest declares `top.aporia.tinyasr.internal.capi`, with
unique name `top.aporia.tinyasr:tinyasr-kmp-cinterop-tinyasr`; verified
common/Native package metadata and JVM classes contain only the current
namespace. The attested native archive is unchanged (Mac SHA256
`bcff676bb9076582524c7a6eb0f85a7a6e47784d16552b9b89e4784fc8bb3e5f`);
actual new Mac JNI dylib has all 12 expected renamed exports, SHA256
`4ca697cf5efa81de5e90526c22d1a269c0f76886ba28737f3210179171a43fdd`.

- All 80 model-free common JVM tests passed.
- Ordinary root-coordinate independent JVM and Native Kotlin Toolchain
  consumers compiled, linked and ran. The separate ordinary Gradle KMP
  root common metadata/JVM/Native executable tasks also succeeded;
  all four runs reported `PASS root-coordinate ABI10 FILE17 LIVE17`.
- The same normal full graph compiled main+test core/audio sources for
  all six existing targets. No iOS, Android or Web runtime was run.
  The actual dual ABI Android packaging adapter verified 12 exact JNI
  exports each, both ELF machines and all PT_LOAD alignments 16 KiB,
  AAR 2,342,897 bytes SHA256
  `24a77ff8299cae6b6a1bbbfc94e9804b4a2b823193c1867722115168c58042ff`.
- Actual optional Mac JVM audio stage verified 8 exact JNI exports
  using the existing pinned miniaudio source; JAR 342,066 bytes SHA256
  `d98ac9f0ba56f77d9f4ec50fa42749d664c5a9e51a09a3746fb9352d46ef8e00`.
  Five generated JVM model descriptor modules compiled against fresh
  core in a new private legacy-format locator; no model payload packaged.
  Existing packaging/pack-guard Python tests passed 10/10 and 2/2.
  Older sample-only `org.tinyasr.*` Maven groups are private staging
  locators, not the agreed public family. Future proposed artifact
  family uses `top.aporia.tinyasr` for core/audio/model artifacts.

The commands below use the same isolated pinned local caches and network
denial (Gradle loopback only). Earlier #129/#130/#132 evidence and receipts
are unchanged. The test-app bundle identifiers were also normalized for
future source builds; previous device/permission results are tied to
their original app identities. No new permission or device run, no new
model/resource acquisition or public release/signing. Producer cinterop
path metadata remains a separate reproducibility gate.

## Historical #132 candidate after first Kotlin package normalization

At #132 the maintainer had approved the base package `io.github.ictimon.tinyasr`
before release, with optional `.audio`, `.packs` and non-public
`.internal` subpackages. Maven group remains `io.github.ic-timon`;
artifact families are `tinyasr-kmp`, `tinyasr-audio` and
`tinyasr-model-<pack>`. Existing private pack staging identities
are not public coordinate claims. No API behavior, C ABI, native library
name, asset path, upstream pin or attestation table changed.

From source commit `2ceeb206c884d2eba50f92ec9ce0997ea2763cfb`, the
same private projection/build below generated a fresh **different**
repository at the approved local alpha.1 coordinate. The
[new exact receipt](normalized-local-receipt.json) records all 13 actual
files, SHA256 `e1423749b08d6863f998ecfecdc4df4a1e9a9c90768d1e7f1cd53faf84f37eb8`.
Both earlier receipts remain byte-identical historical evidence.
Actual JVM JAR size 1,488,495, SHA256
`5b16a7df57c06e610930a39896426fcabd0d097c260022f794fdbbaca18cc974`.
Actual Native cinterop KLIB size 7,429,497, SHA256
`a17a26e29691388fd280fdd4f56b2d049f2486e7f3f626cf06f7208626be26bb`.
The verifier now checks JVM class names and Native/common metadata
packages, and the embedded archive remains exactly attested (Mac SHA256
`bcff676bb9076582524c7a6eb0f85a7a6e47784d16552b9b89e4784fc8bb3e5f`).
The unchanged attested native builder still generates its legacy
intermediate .def; the actual Toolchain registration changes exactly
the package line, and the compiled cinterop manifest declares
`io.github.ictimon.tinyasr.internal.capi`. The new Mac JNI dylib has
12 exact normalized JNI exports, SHA256
`8fb12c99fae19412c549e30b6cd5c8d9eb7a943c83ba3bfb393deeba14c333c8`.

Actual network-denied private rebuild and finite regression:

- All 80 model-free common JVM tests passed.
- Separate ordinary JVM and Native Kotlin Toolchain root-coordinate
  consumers compiled/linked/ran; independent Gradle KMP common metadata,
  JVM and Native executable tasks also passed. All four runs reported
  `PASS root-coordinate ABI10 FILE17 LIVE17` with the same pinned English PCM.
- Full normal Toolchain `build` compiled core and optional audio main/test
  sources for JVM, Android, macosArm64, iosArm64, iosSimulatorArm64 and
  wasmJs (tests compiled, not all executed). Android arm64-v8a/x86_64
  JNI links each had 12 normalized exports and all PT_LOAD alignments
  16 KiB. Existing strict AAR adapter produced actual 2,345,842-byte
  AAR SHA256 `3fcb788c6ae1f627fbf67e05030d10039210716a517e978d3ac6bc47fa8c0b70`.
- Separate optional Mac JVM audio stage linked the existing exact pinned
  miniaudio source, 8 normalized JNI exports, JAR SHA256
  `a4f49f4ea1c05f96d7df34b254c2258cf9c47efce998e716e657e4b4a254d171`.
  Five generated JVM model descriptor modules compiled against freshly
  built core via an isolated private core locator, no model asset
  packaging. Android packaging unit tests 10/10 and JVM model pack
  staging guard tests 2/2 passed.

All wrapper commands used existing pinned isolated bootstrap/cache,
explicit own home and Maven repo, network denied (Gradle loopback only).
The model-free common test used the existing safe test environment
with the global shared-cache flag placed before `test`. No new
dependencies downloaded. No Android/iOS device or emulator, microphone,
browser, or other actual platform runtime exercised. No formal signing,
public registry, upload or release. The previous path-metadata producer
reproducibility gap and all original platform/release gates still apply.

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

## Unsigned publication metadata/source-classifier shape (offline)

On main `fee47bb09d1a04988b8a3042290bccd8e59c7c5a`, checked the
actual pinned Kotlin Toolchain 0.15.0 `schema-jvm.jar` generated
declarations via JDK21 javap. PublishingSettings supports
`publishSources`, `signArtifacts`, `checksums` and custom POM;
PomSettings supports description, name, URL, developers, license and
SCM. There is no documentation generation setting in that schema.
The existing #133 local historical POMs had identity and Apache
license but no description/project URL/developer/SCM information; no
sources JARs. Root had no Javadoc; both leaf 420-byte Javadoc JARs
had a manifest and README explicitly stating docs are unavailable.

Use the same existing locked offline producer commands above, but
pass `--publication-shape` to prepare.py; this opts the **private
projection only** into actual Toolchain source classifiers and POM
metadata, with signing explicitly disabled. Never use a public
repository destination. Use `--publication-source "$SCRATCH/producer"`
on verify.py in addition to its existing three arguments. This
checks each source classifier byte-for-byte against the exact
projection source fragments, validates POM fields and GMM source
variants, preserves existing ABI10/native archive verification and
emits separate SHA256SUMS and inventory. It does not add remote
checksum sidecars or sign artifacts.

Actual isolated network-denied Mac ARM64 Toolchain 0.15.0/Kotlin
2.5.0 publish mavenLocal succeeded against a fresh private repo:
16 artifact/metadata files, 3 modules, 3 generated source JARs,
all POMs contain the project name, description, repository URL,
Apache license, public GitHub handle/profile URL (no personal email),
and SCM. Dependency XML is unchanged compared with #133. Actual
source classifier verification:

| Module | Kotlin files | Bytes | SHA256 |
|---|---:|---:|---|
| root common metadata | 19 | 47012 | e4f81fd18d8132afe2eb3e2c1efda586f0921e7e4d7b26e2ebc99844284117a1 |
| JVM | 27 | 59912 | 7c7e6a3518f250078737229707bf4c09ed441444dd14ac19105dc41b57515203 |
| macOS ARM64 | 24 | 56110 | 5c6e60eab688b15dc647396dd48692976dcd1e33653d9ce7487ae2855be02437 |

All exact source contents matched; no model/audio payload. Existing
strict Mac archive key 4983302686… and archive SHA256 bcff676b… were
unchanged; JNI library remained 4ca697cf… with 12 expected exports.
Historical artifacts/receipts remain unchanged; the new local
inventory SHA256 is
`0c5a28aeaf11cfb5fc738fadb63194586c86880045268d6c7651b4be8f7365da`.
A model-free source classifier altered/extra-content, noncanonical
manifest, unexpected/nonempty directories and duplicate entry
negative test passed. A scratch copy of actual publication GMM with
JVM runtime/source file references exchanged (valid original file
digests) failed exact variant classifier binding; original
publication still passed with identical inventory SHA256. Each GMM
variant now binds exact classifier payload/attributes and matching
root redirect. No new runtime behavior or ordinary dependency changes in
this projection; prior actual runtime evidence is #133, not a
new inference run.

Toolchain still emits the two explicit leaf documentation
placeholders, no root Javadoc. Native platform KLIB is distinct
from the JVM JAR. No generated API docs, signed bundle, Central
validation or formal admission is claimed. The root artifact and
leaf docs policy, remote checksum/signature validation and all
scope/provenance/release gates remain separate. No new tools,
downloads, credentials, public upload, or signing.

## Local unsigned checksum/documentation shape (exact #147 input)

The [official Central requirements](https://central.sonatype.org/publish/requirements/#supply-javadoc-and-sources)
permit explicitly labeled README documentation placeholders and require
MD5/SHA1 checksum sidecars. This local helper adds only the missing
root JAR documentation pointer (not generated Javadoc) and checksum
sidecars; the two Toolchain-generated leaf placeholders and Native
KLIBs remain byte-identical. The root pointer explains the core-only
public API, offline verified model catalog and links to the public
project README. No GMM/POM/runtime bytes are rewritten.

Use the exact independently reviewed #147 private local artifacts and
evidence (inventory SHA256
`0c5a28aeaf11cfb5fc738fadb63194586c86880045268d6c7651b4be8f7365da`).

```sh
scratch=$(mktemp -d /private/tmp/tinyasr-unsigned-shape.XXXXXX)
python3 spikes/alpha1-local-maven/unsigned_bundle.py \
  --repo "$EXACT_147_PRIVATE_REPO" --evidence "$EXACT_147_EVIDENCE" \
  --output "$scratch/bundle"
```

Checks exact receipt, every file/notice and input SHA256SUMS,
refuses extra/missing artifacts, verifies the generated classifier is
not already referenced by GMM, and creates a new exclusive private
container before copying and validating. A single rename exposes
`bundle/complete/repo` and separate notices/unsigned.json, no overwrite
of existing output. As with the existing offline handoff, this assumes
stable caller-owned private scratch, not an adversarial concurrent writer.

Actual command passed on Mac ARM64: 17 original/generated artifact and
metadata files (16 exact original, one new root documentation JAR),
34 required digest sidecars, four unchanged notices. New root
documentation JAR 1094 bytes, SHA256
`3b06d9597c913e222cfe66d464d72ef8998996f8dd505b26b9482036cb6a1725`.
Unsigned receipt SHA256
`3025072978204fc4947b1b1e39a00bdc40dc93de663718ed7a068acd22939782`.
Independent recomputation checked all original bytes and all 34
checksum values; no .asc files. Model-free deterministic/exclusive
documentation JAR test passed; adding one unexpected file to a scratch
copy of actual #147 input was rejected before generating output.
No new SDK build/inference, dependency download, signing, credentials,
namespace verification, upload, tag, or release. This does not prove
Central would accept the metadata/Native packaging or the eventual
signed bundle; original platform, trust, version and release gates
remain open.
