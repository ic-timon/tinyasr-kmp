# Optional Android bundled model pack AARs (local-only)

Separate Android pack artifacts, using the **same pinned compressed and
decoded model descriptors** as the [JVM local packs](../jvm/README.md).
This opt-in path is not the default SDK graph, a public coordinate or release.
No weights are in Git; stage only from the six already verified exact HF
gzip files outside any checkout/worktree (only the selected files are
required).

## Ordinary consumer

Add the desired AAR dependencies. Each includes one ASR weight and a tiny
typed binding; all reference the same transitive common (VAD/LID) and
current core SDK AAR. TinyPar is now explicit opt-in. The v2 private
coordinates and descriptor revisions are distinct from v1, and decoded
content hashes are unchanged; old artifacts/installations are not
overwritten. No model weights or JNI are copied into other packs.

```kotlin
dependencies {
    implementation("org.tinyasr.localpacks:tinyasr-model-latin-android:0.0.2-local")
    implementation("org.tinyasr.localpacks:tinyasr-model-mandarin-android:0.0.2-local")
}
```

```kotlin
import top.aporia.tinyasr.*
import top.aporia.tinyasr.packs.*

val packs = AndroidModelPacks(applicationContext)
val installed = ModelStore(privateExistingStore)
    .install(ModelSet.auto(packs.latin, packs.mandarin))
withTinyAsr(installed) { asr ->
    asr.recognize(mic).collect { update -> /* render */ }
}
```

The caller supplies its application context and existing private store root.
A single context-bound holder owns the shared common descriptor; extension
properties are contributed by selected separate language dependencies. No
global context, model filenames or path registry in consumer code. Optional
Cantonese dependency/accessor is `tinyasr-model-cantonese-android` /
`packs.cantonese`. `mic` is a host-authorized SDK-owned input; this feature
requests no microphone, storage or network permission, and requires no device
or OS interaction. Host decides where to install the models. The actual
compile-only example is [Usage.kt](consumer/src/main/kotlin/spike/models/Usage.kt).
Existing exact language and configurable Auto choices are unchanged.

For optional paragraph formatting add the separate private
`org.tinyasr.localpacks:tinyasr-model-paragraph-android:0.0.2-local`
AAR and compose the shared descriptor explicitly:

```kotlin
ModelSet.auto(packs.latin, packs.mandarin, shared = listOf(packs.paragraph))
```

The shared paragraph descriptor has no implicit language dependency; the
AAR uses the same common context binding dependency. No TinyPar weight
or binding is present in the default application. The selected model set
shares one verified common role by content identity; adding paragraph
uses exactly one additional existing pinned decoded blob.

The application assets are merged by Android, unlike each JVM JAR code source.
The source opens a single explicit pack-specific asset via
`AssetManager.ACCESS_STREAMING` (bounded 64KiB chunks), with runtime compressed
and decoded SHA/size verification by the existing ModelStore. Asset paths
use an opaque `.pack` suffix after logical `.gz` names. This is necessary:
the actual first AGP build with plain `.gz` inputs stripped that suffix and
silently decompressed the bytes during packaging. No runtime input could
have matched the gzip descriptor; the APK readback exposed that before
release. The neutral suffix preserves exact encoded bytes and logical
descriptors on both platforms. No classpath scan, implicit fetch, or
assumption about APK ZIP compression method; bytes returned from the
APK entry are checked against the compressed pin.

## Local staging (pinned existing toolchain, network denied)

Build the current actual Android core as documented in
[Android packaging](../../docs/evidence/G8-android-audio.md#reproduce-local-only-compile-proof),
using the existing native-build `prepare`/Toolchain Android build and
`native-build/android-package.py aar` to verify/stage the dual JNI artifact.
Pass that verified local AAR to the model pack adapter. As in the local JVM
path, use isolated caches, new scratch directories and a private local
repository, never the user's MavenLocal or a remote registry.

```sh
python3 model-packs/android/packs.py core --aar "$CORE_AAR" --output "$SCRATCH/core-repo"
python3 model-packs/android/packs.py prepare --output "$SCRATCH/modules" --pack latin --pack mandarin
(cd "$SCRATCH/modules" && \
  KOTLIN_CLI_JAVA_OPTIONS="-Duser.home=$SCRATCH/home -Dmaven.repo.local=$SCRATCH/core-repo" \
  ./kotlin --shared-cache-dir="$ISOLATED_KOTLIN_CACHE" build -p android \
  --build-dir="$SCRATCH/pack-build")
python3 model-packs/android/packs.py stage --build "$SCRATCH/pack-build" \
  --models "$VERIFIED_HF_MODEL_DIRECTORY" --output "$SCRATCH/pack-repo" \
  --pack latin --pack mandarin
```

Repeat `--pack` to choose the required binding/resource closure in
both commands; common is included once, paragraph is explicit
(`--pack paragraph`), and duplicate selections are deduplicated.
With no `--pack`, both producers retain the previous complete five-pack
v2 behavior. Selected coordinates, descriptors and context accessor
helper are unchanged.

The Toolchain only compiles Android descriptor modules; the narrow staging
adapter adds exact checked streaming assets/licenses to the generated
AAR. The pinned Toolchain supports `kmp/lib` with only Android (not
`android/lib`). Core remains its own verified AAR. Same selected pin and
Git checkout guard as JVM, exact expected binding code entries,
permission/component-free minSdk23/target36 manifests. Only selected model input bytes and selected binding AARs are verified
before staging; output must be new, outside Git and use ordinary
non-symlink paths (on Mac use physical /private/tmp instead of /tmp).
The completion receipt is committed only after all selected output
is written and verified; failed partial output is not reusable. Artifact build tree must be trusted/exclusive; this
does not sign or secure arbitrary class files or publish release metadata.

For ordinary independent compile proof copy [consumer](consumer/) into fresh
scratch, merge the private core and completed pack coordinate directories
into a fresh private local locator, use existing isolated Gradle cache and
SDK view without NDK; no Rust/Cargo needed by the consumer. Run
`gradle --no-daemon --offline -Duser.home=<scratch/home>
-Pandroid.builder.sdkDownload=false -PfixtureRepo=<private-locator> assembleDebug`
under external network denial (local loopback only for Gradle locks).
For the separate optional consumer copy to another fresh scratch, replace
`src/main/kotlin/spike/models/Usage.kt` with
[optional/Usage.kt](consumer/optional/Usage.kt) and pass
`-PwithParagraph=true` to Gradle. The samples have no launchable component
or permission; never install them on a device as part of this staging
proof. Inspect actual built APK using
`python3 model-packs/android/verify-apk.py "$CORE_AAR" "$APK"`
(add `--paragraph` only for the opt-in APK),
`zipalign -c -P 16 -v 4 "$APK"` and `aapt2 dump permissions "$APK"`.

## Actual v2 default/optional no-device proof

Fresh actual current Android core on macOS ARM64, Kotlin Toolchain
0.15/Kotlin2.5.0, SDK36/NDK28.2.13676358, verified dual native archive
keys and JNI exports (12 each; 16KiB PT_LOAD). Core AAR 2,337,427 bytes
SHA256 `c08f9be27ef789a579b879ea5c63c56ef9716b96c39b7e995081fa92d90f3abf`.
Five new private v2 AARs (no overwrite of v1):

| Pack | Encoded bytes | AAR bytes | SHA256 |
|---|---:|---:|---|
| common VAD/LID | 5,814,857 | 5,856,683 | `44c536b2c3da266b8607a18b6ca696280444f8f930c9ac96a40ce0ee249b9b76` |
| latin | 32,201,841 | 32,236,063 | `6e104b24492e62a228a322771b6c51e894f3640d0ee58cd77194d9df034887d0` |
| mandarin | 37,248,428 | 37,282,671 | `1027437273251f21a4ed55abc81e02217e655a5d53887434dc550844aa793010` |
| cantonese | 39,728,127 | 39,762,347 | `ac4e70495a890bca2cee5f73c19d68641515f343d27612cefa386d4849a93912` |
| paragraph | 714,826 | 748,973 | `6f27a23d8836d13d79fe28be5cfe590c6294b0ff5aa342c94a010fad05da42db` |

Actual private POM graph: every pack references exact v2 core, each
non-common AAR also references the same exact v2 common binding in
compile scope. No extra dependency version or unnecessary weight.
Independent source-free AGP9.2.1/KGP2.5.0 Gradle debug builds, only actual
selected model coordinates (default two, optional three), 36/36 tasks
each offline under local-loopback-only network rules. The first isolated
Gradle cache lacked AGP plugin, then used the existing exact previously
warmed project-owned cache; no dependency acquisition.

| APK | Encoded assets | APK bytes | SHA256 |
|---|---:|---:|---|
| default | 75,265,126 (four) | 81,189,077 | `e40afb11c9fe0865995de1f27ed741bf70a4638b203931586dcc0105c9d384aa` |
| paragraph opt-in | 75,979,952 (five) | 81,917,450 | `624b224d64826f2acd7f53eed11b2ee5d816d4aa4fcd1d0d25768a2974b00978` |

Exact asset names, encoded SHA/size, license bytes and selected DEX
binding classes verified. Neither APK contains Cantonese model/binding;
default also contains no TinyPar model/binding, optional adds precisely
one TinyPar gzip member with the existing pin
`cc84c450dd4e4fd84932e09f1e4154cced22ce2026a2e949d26ceeca072a4d50`.
Each contains the same core ARM64/x86-64 JNI byte identities as v1 below,
uncompressed and 16KiB aligned at offsets 1,933,312 / 3,702,784. Native APK
verifier, zipalign16KiB PASS; aapt2 dump permissions package-only both.
Actual verifier rejects optional APK as default and vice versa. D8 Kotlin
metadata rewrite warnings still observed (330 default, 5 optional with
shared warmed transforms); minified/release compatibility not proven.
No runtime AssetManager/model installation, recognition, real device,
AVD, permissions, downloads, public distribution or API freeze. #25/#41
remain open.

## Historical v1 no-device proof

Mac ARM64, Kotlin Toolchain0.15.0/Kotlin2.5.0, JDK21, pinned Android
SDK36/NDK28.2.13676358; external network denied, no downloads. Current
actual core AAR 2,326,361 bytes SHA256
`63117b3dd63d9e2a26b2512154d8fbce3c9d87705f3e8d8d88f35b04ec242387`.
Existing strict native archive and JNI checks passed, both ABI Android libraries with 12 JNI exports each (no test hooks; 16KiB PT_LOAD).

Four actual optional AARs, after neutral suffix correction:

| Pack | Encoded bytes | AAR bytes | SHA256 |
|---|---:|---:|---|
| common | 6,529,683 | 6,571,840 | `d20e15eb620be681e7b9ed30e2bb121492391d61e626dbf8e8751fcba2a5bac9` |
| latin | 32,201,841 | 32,236,061 | `d58305a2c168e16ec1c55a2126497ae0403db935091c762f1593ee354a03af4e` |
| mandarin | 37,248,428 | 37,282,668 | `c295b23288ec0f2886ff9dd429469bfec952d8ff5b8416409b9527b72834eb3a` |
| cantonese | 39,728,127 | 39,762,344 | `6464182c891fc2a26bd50e3ba097194c00c23e650afaa27bfaee7c484ef46de6` |

Actual independent AGP9.2.1/KGP2.5.0 debug consumer with only Latin +
Mandarin Android pack coordinates built 36/36 tasks, APK 81,887,960 bytes
SHA256 `40af794a32bf99f4873113bc30bb8f95695f444b4b7ce6e146d6ec22c5f05c54`.
Actual merged APK exact five selected gzip asset members
(total 75,979,952 bytes before outer APK compression), exact upstream encoded
SHA-256 and sizes, one common set, selected pack byte-identical license sidecars / no
Cantonese binding or weight, actual public SDK and usage DEX classes.
No standalone decoded model entries. Exact core JNI bytes both ABI:
arm64 SHA `b12b4feb89f348af5295f8b28d8eaa7dc91de6c4f5169d6956ebc60d254db256`
offset 1,916,928; x86_64 SHA
`aac7841095f2d5a974f276a51694ab7df900211cbab37bea1a8c6b4691a8f2f5`
offset 3,686,400. Existing APK native verifier and zipalign16KiB PASS.
`aapt2 dump permissions` output package only, no permissions.
D8 Kotlin2.5 metadata rewrite warnings remain (324 in initial fresh
compile; seven newly rewritten in corrected fresh consumer as shared
Gradle transforms cached core/dependencies); release/minified
compatibility remains a separate gate. This does **not** prove Android
runtime recognition, actual AssetManager device reads, permissions
or platform acceptance.

Repeat final stage receipt byte-identical; previous plain-gzip APK
rejected by actual verifier. Shared helper factoring keeps existing JVM
generated modules byte-identical and repeated JVM pack receipt identical;
existing inert checkout/worktree guard 1/1 PASS. No model weights or
APK checked in/uploaded, no actual Android execution.

## Selective Latin-only no-device consumer

Prepare/stage with only `--pack latin` and an input directory containing
only the exact three earlier verified Latin/VAD/LID gzip files
(38,016,698 bytes). The private core and pack repository locator then
contains only the core, common and Latin coordinates. Copy the ordinary
consumer into new scratch, substitute
[latin/Usage.kt](consumer/latin/Usage.kt) for its application source, and
build with `-PlatinOnly=true` (the only direct dependency is the Latin
AAR). Verify the actual APK with `verify-apk.py "$CORE_AAR" "$APK" --pack latin`.
The earlier two-language and optional TinyPar verification syntax remains
unchanged. No selected pack contains duplicate JNI libraries.

Actual local macOS ARM64 Kotlin Toolchain 0.15/Kotlin2.5.0 Android
common/Latin binding compilation and staging, then separate AGP9.2.1 /
Gradle9.8.0 offline ordinary source-free APK build (36/36 tasks) passed.
Reused the exact independently verified #133 Android core AAR at
`7cb676a8fc8e0162c67d6fb4a4876196c78c7e96`; the current core Kotlin
changes since then are JVM-only, and JNI bridge changes are Windows
conditional branches and same-valued constant renaming, not a fresh
Android core/JNI rebuild. Actual APK exact core JNI bytes for both ABIs,
16KiB stored data offsets, zipalign verification, exact selected
three asset size/SHA and license bytes, ordinary core/common/Latin
DEX signatures and absent Mandarin/Cantonese/Paragraph bindings.
`aapt2 dump permissions` gave only the package line. The application has
no launchable component. No emulator/device install, runtime or
microphone test here; prior #126 separately records ordinary ARM64
SDK runtime. D8 emitted 653 D8 warning lines, of which 329 were
unexpected Kotlin metadata rewriting warnings. Minified/R8 and
formal public consumer compatibility remain unverified.

| Artifact | Bytes | SHA256 |
|---|---:|---|
| reused Android core AAR | 2342897 | `24a77ff8299cae6b6a1bbbfc94e9804b4a2b823193c1867722115168c58042ff` |
| selected common AAR | 5857117 | `222c1623da036cf90937a1ac7e7d54cd8c4523e6742dcba7f4dcee9e7fc11cab` |
| selected Latin AAR | 32236422 | `bf77fd838a51e95cd4dae5b1518ef17c4f7c4c8faace3dcad318f9c327f1f1f1` |
| selected APK | 43924856 | `8cb26f10b044bef2fcaa942a2bcadf14b257bb6426b6c2cd1a95facb023c32bd` |

Completion receipt SHA256
`1c08b180cbe6ed149ea47c427cfde1148666fe54974b1666d61b82881f4a38a0`.
Actual arm64-v8a JNI SHA256 `40b3393a0b5abe55b472185b8cd4f99f2506cd8bc4e59135fd85fee3276cd59e`,
APK data offset 1933312; x86_64 JNI SHA256
`54048d0ab4d0dbad8d61111f7002bb4df2450c46c5151dfc266289b23134f01f`,
offset 3702784. Three new model-free tests passed (selection/default
compatibility, stable accessor, selected-only stage, missing/wrong
pin, malformed binding, symlink/checkout guards, partial copy).
No new downloads, unselected model reads, raw model data committed or
uploaded, actual device activity, publication, release or widened
platform claim. #25/#41/#19/#22 stay open.
