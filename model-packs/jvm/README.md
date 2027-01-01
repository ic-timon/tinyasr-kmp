# Optional local JVM model pack artifacts

These opt-in packs are **not** part of the default SDK build, ordinary core
artifact, remote publication, or a release. This directory contains binding
source and a staging tool, **no model weights**. It uses the exact selected
Hugging Face model revision already locked and locally verified in
`upstream.lock`. Do not stage inside any Git checkout/worktree or upload artifacts. The stage
refuses both lexical and resolved physical destinations inside a checkout,
including symlink aliases, before reading inputs or writing weights.

## Developer usage

For a private local locator, add only the desired language coordinates, e.g.:

```yaml
dependencies:
  - org.tinyasr.localpacks:tinyasr-model-latin:0.0.2-local
  - org.tinyasr.localpacks:tinyasr-model-mandarin:0.0.2-local
```

Each language pack includes one compressed ASR weight and its small generated
typed binding. All have the **same single** transitive common pack (VAD and LID) and core SDK dependency. No common weights or core code are copied into
the language JARs. To use Cantonese, add the corresponding coordinate and
import `CantonesePack`. The names identify the exact pinned packs, not arbitrary
language combinations or a promise of new model support.

To enable optional paragraph formatting, additionally declare
`org.tinyasr.localpacks:tinyasr-model-paragraph:0.0.2-local` and import
`top.aporia.tinyasr.packs.ParagraphPack`:

```kotlin
val formatted = store.install(
    ModelSet.auto(LatinPack, MandarinPack, shared = listOf(ParagraphPack))
)
```

Default common is VAD/LID only. The new paragraph pack contains only the
exact TinyPar gzip; common is a code-source helper dependency, not a
second model graph entry. New private coordinates use 0.0.2-local and
all descriptor revision identities end in `-v2-<name>`. Prior private
0.0.1-local artifacts and markers are not overwritten or rebound.
Decoded SHA content identities are unchanged, allowing the existing
ModelStore content cache to verify/reuse old matching blobs across
compositions. No migration/delete of an existing store. Use the new
family together, not a mixture of v1 and v2 private coordinates.


```kotlin
import top.aporia.tinyasr.*
import top.aporia.tinyasr.packs.LatinPack
import top.aporia.tinyasr.packs.MandarinPack

val installed = ModelStore(privateExistingDirectory)
    .install(ModelSet.auto(LatinPack, MandarinPack))
withTinyAsr(installed) { asr ->
    asr.recognize(mic).collect { update -> /* render */ }
}
```

Here `mic` is a previously host-authorized owned audio input. No automatic
microphone request, network access, or manual model filenames/directories:
only the host's private store directory. `ModelSet.auto` uses the explicit
catalog; callers may still pass an exact language or configured Auto options.
This JVM JAR layout now mirrors explicit optional Web paragraph composition.
Android and Apple layout alignment remains separate work. No public
coordinates or frozen API are asserted. Profiles are not needed to select a
subset; use these explicit language dependencies.

## Reproducible private staging

Take an already verified isolated SDK JVM locator from the
[local staging procedure](../../spikes/g2-07-public-jvm/README.md) on the
current SDK source, and only the selected **HF revision** gzip files (not
alternate GitHub encodings). A Latin-only selection needs Latin ASR,
Silero VAD and TinyLID; no Mandarin, Cantonese or TinyPar input.
Use a new private scratch root outside the repository and existing pinned
isolated Toolchain 0.15.0, Kotlin 2.5.0, JDK21 and caches. No acquisition is done
by this tool. Example from the repository:

```sh
python3 model-packs/jvm/packs.py prepare --pack latin --output "$SCRATCH/modules"
(cd "$SCRATCH/modules" && \
  KOTLIN_CLI_JAVA_OPTIONS="-Duser.home=$SCRATCH/home -Dmaven.repo.local=$SDK_LOCATOR" \
  ./kotlin --shared-cache-dir="$ISOLATED_KOTLIN_CACHE" build -p jvm \
  --build-dir="$SCRATCH/build")
python3 model-packs/jvm/packs.py stage --build "$SCRATCH/build" \
  --models "$VERIFIED_HF_MODEL_DIRECTORY" --pack latin --output "$SCRATCH/pack-repo"
```

Set the existing pinned isolated bootstrap/cache environment as in the SDK
staging procedure; run with external network denied. The script builds no
models: repeated `--pack` selects a deterministic deduplicated set of
v2 binding modules with the single required common helper dependency.
For example `--pack latin --pack paragraph` stages common, Latin and
optional TinyPar, not Mandarin or Cantonese. Omit `--pack` on **both**
commands for the historical all-five v2 behavior (all six gzip inputs).
The selected set must be used consistently for prepare and stage. Use
physical scratch paths (on macOS resolve the system `/tmp` alias); selected
input/build/output directory symlinks and existing output are refused.
The separate `stage` validates **only selected** compressed and decoded
size/SHA256, exact selected binding JAR entries before creating output,
includes preserved license/notice sidecars and writes selected raw gzip
members as ZIP_STORED entries in their individual JARs. It rechecks staged
bytes and commits `pack-receipt.json` only after the entire selected closure
passes. Never consume
a failed stage or a partial output lacking that receipt; use a fresh scratch
output. The tool trusts the exclusive local build tree and already reviewed
compiler output, not arbitrary untrusted class files. The exact pinned
TinyASR model Apache text is included; common also includes original Silero
and Whisper MIT texts and applicable attribution inventory. No model
redistribution approval is inferred.

For the ordinary source-free consumer, merge the completed private pack
locator and private SDK locator into a fresh scratch local Maven repo (copy
only their actual coordinates; never user MavenLocal). For Latin-only
the optional coordinate is solely `org.tinyasr.localpacks:tinyasr-model-latin:0.0.2-local`;
the common and core dependencies resolve transitively. The actual
[selective Linux example](../../spikes/linux-selective-jvm-packs/Main.kt)
uses only that coordinate. For the earlier two-language example, select
both `--pack latin --pack mandarin`, set the private repo as
`-Dmaven.repo.local`, copy [Usage.kt](Usage.kt) as `app/src/Main.kt` and the
existing [PCM helper](../../spikes/g3-04-auto/platforms/JvmPcm.kt), add the two
language dependencies above to a JVM app and use the existing pinned public
fixture directory as its second argument (the first is a new empty physical
store directory). No model paths/resources are supplied to the consumer.

The generated descriptors refer to the exact model file sizes/hashes and
common descriptor dependency. Their source reads only the anchor class's
own local code-source JAR with `JarFile`, using an exact pack-specific member
name; no classpath search, network or directory guessing. The SDK verifies
the encoded and decoded streams through existing bounded install logic.
The trusted stable local artifact assumption remains; this is not an
arbitrary hostile-classloader/container or JAR signing scheme.

## Historical v1 local verification (prior common including TinyPar)

Mac ARM64, network denied, using the actual staged SDK from the model-set
implementation (JAR SHA256
`88c4dbcbe4ad99a5fcd5bbd239102e36116ba483040153e42e21c1a853ee2fbb`).
Four actual compiled/staged private JARs:

| Pack | Compressed weight bytes | Actual JAR bytes | SHA256 |
|---|---:|---:|---|
| common | 6,529,683 | 6,578,398 | `926b24e5a9e41c60ac35a54c1c7bec572baf3f1a5554b6c97a5f0f9f58ae34fc` |
| latin | 32,201,841 | 32,236,460 | `b1bbe1be7663b6c889d2feb5849a9c1e3126d9056b8206734909c7a0b96fd58e` |
| mandarin | 37,248,428 | 37,283,052 | `e6afd3d5fa3992d4b8928248b93a6fec0deae690f3f837c061c9443e7027280d` |
| cantonese | 39,728,127 | 39,762,687 | `55db7ae5dd6d1714954d0c4bd7c1e860154bed81df10a2ee4eb40cc39819f079` |

The actual source-free Amper consumer declared only Latin/Mandarin coordinates
and ran both existing finite English/Mandarin recordings. Output:
`Bundled Auto en: 17 timed units; explicit same-mode equal` and
`Bundled Auto zh-Hans: 11 timed units; explicit same-mode equal`.
No external model lookup/fetch or model file argument. The resulting private
store contained five verified content-SHA blobs totaling 94,232,209 decoded
bytes (both ASR weights, one each VAD/LID/TinyPar) plus three independently
bound descriptor revision markers; explicit repeated install with throwing
source did not invoke that source. Cantonese artifact bytes/typed binding
were compiled and validated, but no Cantonese runtime was required for this
small sample. No new model evaluation, recordings, device access, release,
publication, or other platform proof.

## Actual v2 selectable paragraph verification

Actual fresh current SDK JVM build on macOS ARM64 with existing pinned
ABI10 archive and verified production JNI resource, offline:
SDK JAR 1,464,600B SHA256
`ad9102bd890a293683b58799eec867552c634172d8fb6ed5bc4d91f55eb56225`;
archive key `4983302686c9ab909dc575eb02e161470801a9e4c30cb56c2f4c942f1c925999`,
dylib SHA256 `eef60c4e5084a8d1443069e2985bfc157b0a8415fc0abcf4697f5e031fafd216`.

Five actual private staged JARs, with exact gzip input/decoded
verification, actual ZIP payload partition and original NOTICE:

| Pack | Payload bytes | JAR bytes | SHA256 |
|---|---:|---:|---|
| common | 5,814,857 | 5,863,184 | `96229491aeeffae45fcf4b4ec257da7b3861960c1d4ed094576460b6aa9eda19` |
| latin | 32,201,841 | 32,236,463 | `555ceb52c3a4dc326d5c4ade32a3e0133576145ac7acc8e1d832014c95c21d15` |
| mandarin | 37,248,428 | 37,283,055 | `49786a037667549d9839eabc94e8af823e663ab25493901a2d02e5785c06e057` |
| cantonese | 39,728,127 | 39,762,690 | `a7e1c3df5e6aa6f4b9239eed500a5134bc37613ecbdadca8c6f884de6aacbb9b` |
| paragraph | 714,826 | 749,207 | `00d990dd7db165b65d3d6a5c860cd07d5ff38fdbde32ac33a7793b735eafa459` |

Run the existing separate source-free Amper consumer with
[Usage.kt](Usage.kt), [consumer.module.yaml](consumer.module.yaml), and
the PCM helper from the prior procedure. Set a fresh physical private
store (macOS `/tmp` is a symlink, use its resolved directory) and
existing fixture root. For the optional consumer use
[ParagraphUsage.kt](ParagraphUsage.kt) and
[paragraph-consumer.module.yaml](paragraph-consumer.module.yaml).
Actual compile+run with only two vs three pack coordinates:
default English 17/Mandarin 11 LIVE units same-mode Auto/exact;
optional English FILE 17 baseline/17 formatted raw timed words equal.
Default store has four verified SHA blobs and three v2 markers; optional
store contains exactly the same four content SHA filenames plus
TinyPar `0a1d94dd4580a67ba3a38946ff66681e2640bf02e411604410a12b6103896ac9`,
with four v2 markers. Explicit cache-hit throwing source not invoked
for either optional/default installation. Two model-free stage tests
passed. The old v1 layout was not rewritten or installed over; no
actual migration of a prior v1 store attempted in this smoke.
No new downloads, actual Cantonese inference, Android/Apple changes,
device/mic, public artifact distribution or release.


## Actual selective Latin-only Linux development consumer

[53118883121](https://github.com/ic-timon/tinyasr-kmp/actions/runs/53118883121)
at `f16cad00e4181e0316a017710b3e046371cfcaca`: SUCCESS in 1m42s,
standard native Ubuntu 24.04 x64 image ubuntu24 20261129.29.1,
pinned JDK21/Kotlin Toolchain2.5/Rust1.98.0. Actual CLI selection
`prepare --pack latin` and `stage --pack latin` generated only common
and Latin bindings and staged only their three exact locked HF gzip
members (38,016,698 B; no Mandarin, Cantonese or TinyPar model input).
Both encoded and decoded SHA/size were verified at the pinned HF
revision, not alternate GitHub encodings. Actual ZIP resources and
receipt keys/coordinates match the selected closure:

| Pack | Payload bytes | JAR bytes | SHA256 |
|---|---:|---:|---|
| common | 5,814,857 | 5,863,756 | `dbbce5d8e64829d5c644dc21a24b575ed97abed9496280dc526968237d605efb` |
| latin | 32,201,841 | 32,236,738 | `cf46de8fdf5c5479d60907fefbb715f46eaa0dc5912ef4543f0197cd9fe4622f` |

Actual separate private ABI10 core JAR 2,783,092 B SHA
`05c4132bab05ea222bd3f1e58469be6f66a7b5a5bc27b8e83bfb24c35e854732`,
Linux ELF SHA `503b7c3fb66231f2a675b23648f8a6854802688371f229bfd2c5cf82043f346a`,
same observed #134 archive/ELF and glibc 2.39 host. Exact
[Linux ordinary consumer](../../spikes/linux-selective-jvm-packs/Main.kt)
declares only the Latin coordinate; it supplies a private ModelStore
directory and the existing 120,640-frame English PCM
SHA `06cc04ae48489b7b21000a2c3bfb6f21d687757791824dd16a5288998aaeed3f`.
Actual ModelStore installation produced exactly three verified decoded
SHA blobs (43,570,770 B) and two descriptor markers; repeated install
with throwing source hit the cache. LIVE auto/exact English same-mode
confirmed units equal, 17 timed units. No manual model path passed to
consumer, no other model coordinate or inference fixture.

Local model-free selective staging regression: 6/6 tests, including
selection order/deduplication, no-option inventory, actual tiny
synthetic selected-only stage, invalid pinned input or binding before
output, symlink/checkout/new output guards and injected partial-write
failure with no receipt and no reuse. Legacy `verify_inputs(models)`
default is preserved for other platform builders. No public API,
descriptor/coordinate/weight revision, default SDK graph or release
change. Temporary branch trigger removed; manual standard public-main
development check only. All actual JARs/models lived in private runner
scratch, no upload, model distribution or public registry; #25/#41
remain open. Mac-only alpha.1 candidate scope unchanged.
