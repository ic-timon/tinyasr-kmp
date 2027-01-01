# Optional Apple model resource bundles (local-only)

Same six verified HF gzip asset pins and typed descriptors as the optional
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
import top.aporia.tinyasr.*
import top.aporia.tinyasr.packs.*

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

The first command uses fixed existing source/asset pins and checks
encoded + decoded SHA/length before staging. The explicit v2 producer
also accepts repeated `--pack` (e.g. `--pack latin --pack paragraph`),
with automatic common closure and deterministic dedup. No option
retains all five v2 modules/resources and v1 retains its four-pack
historical inventory exactly; selection is deliberately rejected in
v1. Only selected v2 gzip files need be present; the scoped common
holder has the same fixed full v2 allowlist regardless of selection,
so descriptors and module identity do not change.
Both outputs must be new outside all Git checkouts/worktrees and use
ordinary non-symlink paths (physical /private/tmp on Mac). One canonical resource set plus
each target's KLIBs and exact dependency receipt; a successful
`pack-receipt.json` only after all selected target leaves validate.
The second command validates the requested layout, selected resource
receipt/pins/notices and every selected target dependency and binding
before creating the output. It copies just selected KLIBs and dependencies to
a separate source-free consumer link tree, compiles only the ordinary
[Usage.kt](Usage.kt) (or [ParagraphUsage.kt](ParagraphUsage.kt) for explicit
opt-in) and existing PCM helper (no friend/producer model
bindings), checks Mach-O platform and iOS15 deployment, and copies
only selected bundle assets with exact hash and original notices.
The demo link accepts `--pack latin` or default Latin/Mandarin,
optionally paragraph (`--paragraph` or `--pack paragraph` with the
chosen language selection); arbitrary other compiled pack combinations
can be linked by the caller with its own app source. With Latin-only,
use the same Mac command below with only English PCM present.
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

## Actual selected Latin-only v2 proof

```sh
python3 model-packs/apple/packs.py build --layout v2 --pack latin \
  --core-build "$CORE_BUILD" --cache "$ISOLATED_KOTLIN_CACHE" \
  --konanc "$PINNED_KONANC" --models "$SELECTED_MODEL_DIRECTORY" \
  --output "$SCRATCH/staged" \
  --target macosArm64 --target iosArm64 --target iosSimulatorArm64
python3 model-packs/apple/packs.py link --layout v2 --pack latin \
  --stage "$SCRATCH/staged" --konanc "$PINNED_KONANC" \
  --output "$SCRATCH/consumer" \
  --target macosArm64 --target iosArm64 --target iosSimulatorArm64
```

Actual isolated local Mac ARM64, Kotlin/Native 2.5.0 and previously
verified #133 core KLIB/cinterop artifacts at
`7cb676a8fc8e0162c67d6fb4a4876196c78c7e96`. Current core changes
since then are JVM-specific, not a fresh Apple core rebuild. The
existing target-specific attested archive inspectors and iOS dependency
receipt checks were run. Six newly built descriptor-only KLIBs
(common and Latin per target), only the three earlier verified
Latin/VAD/LID gzip inputs (38,016,698 bytes, no Mandarin/Cantonese/TinyPar
input). Source-free independent ordinary link compiles
[LatinUsage.kt](LatinUsage.kt), with core/selected dependency KLIBs
only. Actual each app contains exactly common.bundle and latin.bundle
and the three exact resource bytes. All three targets linked; device
and simulator Mach-O platform markers 2 and 7, iOS15 minimum validated.
No model payload in pack KLIBs.

| Target | Common KLIB bytes / SHA256 | Latin KLIB bytes / SHA256 |
|---|---|---|
| macOS ARM64 | 13486 / `fcc55bdb9d7069f98555ddb69ae088b4908089f7572cc73567d6bef8dd91063f` | 5763 / `5e46e4430b54b253b9d44cf11f85b09faf2e4a3e0468e477b4e0afca7f28591d` |
| iOS ARM64 | 13472 / `6f579b8ca1e8f43d03f79248557beab6db51d1b43f42c9ccc90f23dc9f1dde02` | 5750 / `3c8b10cc4bf899317bf9bd0b1bf2d33e67ca0a905733be4c49cbb676962c08f2` |
| iOS sim ARM64 | 13538 / `6823066f9d517e0099835a191c0fb1f1482f75200b24dbfcdebdd05c79750280` | 5815 / `cf3ca49c53e13e549c94716c869946f9d8a14a4c4aa7b2421d9590a1922cbeb9` |

| Consumer | Executable bytes | SHA256 |
|---|---:|---|
| macOS ARM64 / platform 1 | 7246336 | `44d336222c35a2d88c24a53c4a4e8163c8d0abde260ed5407ea7504007fe3fc5` |
| iOS ARM64 / platform 2 | 7210680 | `17e7a485080e7b9edd10e7500577af1ad440d59d360453927108f353a786024e` |
| iOS sim ARM64 / platform 7 | 7234096 | `0c954b0646fe194f93c7c3277edd669dd2e17926e9dae8baf2f619ac32c353ed` |

Completed selection/dependency receipt 5387 bytes SHA256
`4c18aeb9cc52777d3a15bfee3d7e2147edd62ba3f2177d92cf20c1a537fed7e8`.
Only the Mac executable ran, offline with the pinned existing English
120640-frame PCM (SHA256
`06cc04ae48489b7b21000a2c3bfb6f21d687757791824dd16a5288998aaeed3f`):
actual FILE17 and LIVE17, each Auto/Exact same-mode timed units equal,
detected English, existing verified content reused without source call,
exactly three decoded blobs and two installed pack markers.
Four model-free tests pass including historical full v1/v2 receipt
shape/holder allowlist, correct selected-only closure, absent inputs,
invalid/mismatched resource/binding receipt before output, symlink/
checkout paths and no completion receipt on partial copy.
No iOS executable launch, simulator/devices, microphone, new downloads,
raw model upload/commit, remote publication, tags or release. #25/#41
remain open.
