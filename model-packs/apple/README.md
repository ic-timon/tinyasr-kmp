# Optional Apple model resource bundles (local-only)

Same six verified HF gzip assets and typed descriptors as the optional
[JVM](../jvm/README.md) and [Android](../android/README.md) packs. Native binding
KLIBs are independently selectable for each target. The explicitly selected
v2 layout has a VAD/LID-only common bundle and separate optional TinyPar,
consistent with JVM/Android/Web. All pack descriptor revisions and binding
module identities are distinct from v1; no v1 artifact or install marker
is overwritten. KLIBs **contain no weights or
native archives**, and share one core SDK and common descriptor. Resource
content is staged once outside all Git checkouts and copied into each
selected host app's resource bundles, not embedded in each architecture
slice. No public distribution or published coordinates; no weights in Git.

## Host integration

Link the selected target's actual core and platform dependency KLIBs and
the common + desired language binding KLIBs. Copy only those resource
bundles into the host's resources using the standard explicit nested
layout described below. The ordinary Kotlin/Native caller does not
configure individual asset paths.

```kotlin
import platform.Foundation.NSBundle
import io.github.ictimon.tinyasr.*
import io.github.ictimon.tinyasr.packs.*

val packs = AppleModelPacks(NSBundle.mainBundle)
val installed = ModelStore(privateExistingStore)
    .install(ModelSet.auto(packs.latin, packs.mandarin))
withTinyAsr(installed) { asr ->
    asr.recognize(mic).collect { update -> /* render */ }
}
```

A different explicitly supplied host `NSBundle` also works with the same
fixed resource layout. The host owns the private existing model store root;
`mic` is an already host-authorized SDK-owned audio input, not a request
for new capture permission. No microphone, device or network operation
is implicit. The holder owns one common descriptor; language bindings
contribute separate extension properties (add Cantonese KLIB and its
bundle to use `packs.cantonese`). Existing exact-language/Auto options
and explicit local/host transport alternatives stay available.

For optional paragraph formatting link the v2 paragraph binding and copy
its resource bundle. The host then explicitly selects shared paragraph:

```kotlin
ModelSet.auto(packs.latin, packs.mandarin, shared = listOf(packs.paragraph))
```

The default app does not link the paragraph binding or package TinyPar.
Both layouts share exact existing decoded content identities; the v2
optional graph adds one unique paragraph blob.
No global bundle scanning or arbitrary source search; only the supplied
host bundle's exact `TinyASRModels/<pack>.bundle` resource path. The
selected nested NSBundle's resource directory is resolved with POSIX
`realpath`; both bundle and resource root must remain exactly within the
chosen host's canonical expected path. Foundation's URL normalization
preserved the Mac `/tmp` alias in an initial run, which existing strict
ModelStore filesystem checks refused; resolving the explicit root rather
than weakening those checks preserves the boundary. Assets are read through the existing bounded ModelSource.local/ModelStore
regular-file and compressed/decoded integrity checks.

For macOS app bundle use
`Contents/Resources/TinyASRModels/{common,latin,mandarin}.bundle`,
with each nested bundle's `Contents/Info.plist` and
`Contents/Resources/<exact gzip and license/notice files>`.
For an iOS app use
`TinyASRModels/{common,latin,mandarin}.bundle` in the app resource root,
each with flat `Info.plist` and exact assets. The packaging adapter
assembles the selected layout once per application, not once per KLIB
architecture. Separate device and simulator proof applications necessarily
each have their own resources; that is not an XCFramework or universal
app distribution promise. Resource-only bundle Info.plists use package
type BNDL and distinct fixed bundle identifiers.

## Reproducible local staging

Build the current actual core Apple targets using the existing pinned
Toolchain and native-build preparation ([iOS core evidence](../../docs/evidence/G4-01-ios-public.md)):
`./kotlin --shared-cache-dir="$ISOLATED_KOTLIN_CACHE" build -m tinyasr-kmp
-p macosArm64 -p iosArm64 -p iosSimulatorArm64 --build-dir="$CORE_BUILD"`.
Use only existing pinned macOS ARM64 Kotlin/Native2.5.0 compiler, JDK25 and
Konan cache, exact approved locally verified model bytes, with external
network denied. This opt-in narrow local stager reuses the actual Amper
core KLIBs plus pinned Native dependencies, verifies target-specific
attested embedded C archives using the existing inspectors, then
compiles small binding leaves using that same Native compiler (as the
independent core link proof), not a new primary project build system.

```sh
python3 model-packs/apple/packs.py build --layout v2 --core-build "$CORE_BUILD" \
  --cache "$ISOLATED_KOTLIN_CACHE" --konanc "$PINNED_KONANC" \
  --models "$VERIFIED_HF_MODEL_DIRECTORY" --output "$SCRATCH/staged" \
  --target macosArm64 --target iosArm64 --target iosSimulatorArm64
python3 model-packs/apple/packs.py link --layout v2 --stage "$SCRATCH/staged" \
  --konanc "$PINNED_KONANC" --output "$SCRATCH/consumer" \
  --target macosArm64 --target iosArm64 --target iosSimulatorArm64
# Separate opt-in consumer uses the same stage, with one extra binding/bundle:
python3 model-packs/apple/packs.py link --layout v2 --paragraph --stage "$SCRATCH/staged" \
  --konanc "$PINNED_KONANC" --output "$SCRATCH/consumer-paragraph" \
  --target macosArm64 --target iosArm64 --target iosSimulatorArm64
```

The explicit v2 flag is required: the no-flag/v1 mode intentionally
retains the historical v1 common VAD/LID/TinyPar inventory, binding module
names, generated source bytes and receipt shape for the existing #118/#119
simulator/host proof tools. v2 receipts carry the layout and cannot be
consumed by the old layout; v2 KLIB names are suffixed `-v2` and nested
bundle Info.plist identities use v2. Only the v2 generated holder extends
the existing pack allowlist for paragraph.

The first command uses fixed existing source/asset pins and checks all
encoded + decoded SHA/length before staging. Both outputs must be new
outside all Git checkouts/worktrees. One canonical resource set plus
each target's KLIBs and exact dependency receipt; a successful
`pack-receipt.json` only after all selected target leaves validate.
The second command copies just selected KLIBs and dependencies to
a separate source-free consumer link tree, compiles only the ordinary
[Usage.kt](Usage.kt) (or [ParagraphUsage.kt](ParagraphUsage.kt) for explicit
opt-in) and existing PCM helper (no friend/producer model
bindings), checks Mach-O platform and iOS15 deployment, and copies
only selected bundle assets with exact hash and original notices.
This is trusted private local staging of known compiled inputs, not
arbitrary untrusted artifact provenance or signing/publishing.
The iOS program/app directory is link/package-only evidence, not an
installable or signed product or a device launch claim.

Mac command-line finite smoke only, using the existing public PCM fixture
root (not model file paths):
```sh
"$SCRATCH/consumer/macosArm64/ModelPackDemo.app/Contents/MacOS/ModelPackDemo.kexe" \
  "$NEW_PHYSICAL_PRIVATE_STORE" "$PINNED_FIXTURE_ROOT"
```
No GUI/mic or real user audio; never execute either iOS binary as part
of this check. Release/framework format and actual iOS runtime remain
separate gates.

## Actual verified v2 local evidence

Fresh actual Mac/device/simulator ARM64 core build with pinned isolated
Toolchain 0.15/Kotlin2.5.0 and exact attested platform C archives, network
denied. Fifteen actual descriptor-only binding KLIBs (five per target,
about 5.5–13.4KB each), distinct v2 identities, exact common dependency,
no embedded models/native payload. One canonical set of six compressed
resources outside Git. The [v2 receipt](verified-v2-local-receipt.json)
contains all exact sizes/SHA-256; SHA256
`1114b8617f43398171a548438dfdbf73788e4f3818beaed844413aaca122eb7b`.
Existing v1 #108/#118 generated descriptors and holder byte-identical,
16 previously staged KLIB receipt checks passed; v1 resource helper
still selects TinyPar in common. Five mixed-layout/legacy optional
selection checks reject before creating output.

Actual separate independent source-free links (six app directories):

| Mode | Target / platform | Executable bytes | SHA256 |
|---|---|---:|---|
| default | Mac ARM64 / 1 | 7,205,136 | `044d886191ba76d9edff23754b996347e6d76729aabd81d37010e2f5d6ba086c` |
| default | iOS ARM64 / 2 | 7,169,800 | `ab3235f483c622556973371bcb61370caad41eb7082bcf8c2fcd56ac6ec54f9e` |
| default | iOS Simulator ARM64 / 7 | 7,176,384 | `85e66ecfecfa336948c6de315e965f715fdfbf3ea5fd7cdff8feefe5035fcccf` |
| paragraph | Mac ARM64 / 1 | 7,204,208 | `2f2c68ca5f6167f896eeff17b7d26f3d7a1e91d94e74a6fef793bfe66f4d558b` |
| paragraph | iOS ARM64 / 2 | 7,168,888 | `8806837e3d06dbdc3b91090006c5579bbe1494ad9eae02262ca731f7e8ef7fbc` |
| paragraph | iOS Simulator ARM64 / 7 | 7,191,968 | `089d35a36db60102c54b4f778c623e7f6265db0a29215e268d12559be90ac77d` |

Each default app selected four exact encoded assets 75,265,126 bytes;
paragraph app five 75,979,952 bytes. Independent readback of all six apps
verified exact selected KLIBs, bundle membership and identities, asset
SHA/size and license bytes. Neither selected Cantonese; default contains
no paragraph binding or bundle. Both iOS targets min15, link/package only,
not executed or installed. No new device/simulator or permission action.

Actual Mac CLI with existing licensed public PCM (network denied):
English Auto LIVE17 and Mandarin Auto LIVE11 exactly equal same-mode
explicit timed output. Default private store had four verified content
SHA blobs (93,423,173 decoded bytes), three v2 descriptor manifests.
Same store reused by optional app: English Auto FILE17 before and after
TinyPar, raw timed words exactly equal (no formatting-quality claim).
All four previous blob identities/sizes reverified; only new TinyPar blob
809,036 bytes added, total five blobs 94,232,209 bytes and four v2
descriptor manifests. Both sets reinstalled with throwing source to
prove cache hits. No raw weight Git commit, new downloads, public release,
microphone or actual iOS runtime in this packaging slice. #25/#41 open.

## Historical v1 verified local evidence

Mac ARM64, pinned Toolchain 0.15.0/Kotlin2.5.0, JDK25 Native compiler,
existing attested core Apple archives, network denied. Current actual
Amper core three Apple targets compiled and linked test binaries (not
executed in this build). Twelve actual optional binding KLIBs (four
for each target), validated target/compiler/name/common dependency and
no native/weight/resource payload. The
[local receipt](verified-local-receipt.json) records exact SHA256/size for
each KLIB, core/official dependency leaves and all six canonical
compressed resources; receipt SHA256
`5fba1e12d25aabf7c31e90e34a654e6f287bdaa0d8248df42de29fce90e13264`.
Binding KLIBs are only ~5.5–13.5 KB each, not duplicated weights.
Independent actual app link/package (separate source-free link tree):

| Target | Mach-O platform | Executable bytes | SHA256 |
|---|---:|---:|---|
| Mac ARM64 | 1 | 7,157,424 | `b5b6018e9d47c1dfef9ef7a13d33218c91d1dcf1ffd18114f9cd2a432f630b2e` |
| iOS ARM64 | 2 | 7,138,864 | `efc9bc80feeb5890346e8d0ee749632b2437d409474d091999960f8f90b0260d` |
| iOS Simulator ARM64 | 7 | 7,145,168 | `3593f327d93fafb4e9f7b7885e1e8574f819eb2f0ffc45b8f7845a0e1ada81e4` |

Each app selected only common + Latin + Mandarin, five exact encoded
resources totaling 75,979,952 bytes, placed once under selected bundle
paths, verified again against compressed/decoded pins and exact license
sidecars. No Cantonese payload or link dependency in these samples.
Device/simulator both min iOS15; intentionally **not executed**.
Mac command-line app actually ran the existing two finite public fixtures:
`Apple bundled Auto en: 17 timed units; explicit same-mode equal`,
`Apple bundled Auto zh-Hans: 11 timed units; explicit same-mode equal`.
Store had exactly five content-SHA blobs totaling 94,232,209 decoded bytes
(one VAD/LID/TinyPar, two ASR), three descriptor revision markers; repeated
install with a throwing source succeeded without touching it.
A separate owned scratch bundle with the selected nested resource bundle
symlinked outside its expected host location was rejected with no model
files created. Initial Foundation /tmp alias problem was diagnosed and
corrected before this final run. No other platform runtime, GUI/mic,
device/permission access, model downloads/public upload, or release.
