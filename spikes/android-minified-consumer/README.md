# Ordinary Android minified SDK consumer (private package proof only)

Related #22/#19. One source-free ordinary Android app uses only the
private Latin pack coordinate, with the current-namespace #133 core
AAR and common pack transitively resolved from a separate local
repository (the exact independently verified #141 selected artifacts).
No producer source, friend access, Rust/Cargo/NDK, actual Android
execution, mic/permission, host device or publication. The code uses
public ModelStore/ModelSet and ordinary FILE/LIVE/Auto task APIs from
an explicit manifest instrumentation entry, not a synthetic keep-all
rule to make SDK classes survive. No launcher, network, permission or
implicit startup. The sample is not a runtime assertion until separately
executed on an explicitly authorized target.

## Local reproduction

Use the existing pinned isolated AGP9.2.1/Kotlin2.5.0/Gradle9.8.0
SDK view (SDK36, no NDK, minSdk23), host JDK21, isolated private
Gradle and Android user home/cache, network denied (Gradle loopback
locks only). Stage the actual local core and Latin/common AARs as in
[Android selective packs](../../model-packs/android/README.md).
Prepare from the existing exact public PCM fixture, with physical
non-symlink paths and a fresh private scratch directory:

```sh
python3 spikes/android-minified-consumer/check.py prepare \
  --fixture "$PINNED_EN_PCM" --output "$SCRATCH/app"
(cd "$SCRATCH/app" &&
  gradle --no-daemon --offline -Duser.home="$SCRATCH/home" \
    -Pandroid.builder.sdkDownload=false -PfixtureRepo="$PRIVATE_LOCATOR" \
    assembleRelease)
```

Release build type enables R8 minification with the optimized AGP
default rules; no app-side custom keep/dontwarn rules, no SDK ProGuard
changes, no signing configuration. A complete normal release assembly
is **not** claimed: actual offline `assembleRelease` ran R8 and generated
mapping/configuration/usage but failed at `:lintVitalAnalyzeRelease`
because the pinned `com.android.tools.lint:lint-gradle:32.2.1` is not
in the isolated cache. Direct `packageRelease` also depends on that
task and reported the same failure.

For the narrowly scoped local **package-only** evidence, the explicit
following invocation excludes only the release lint task (no committed
lint disable/suppression, no download or toolchain change):

```sh
(cd "$SCRATCH/app" &&
  gradle --no-daemon --offline -Duser.home="$SCRATCH/home" \
    -Pandroid.builder.sdkDownload=false -PfixtureRepo="$PRIVATE_LOCATOR" \
    packageRelease -x lintVitalRelease)

MAPPING="$SCRATCH/app/build/outputs/mapping/release"
APK="$SCRATCH/app/build/outputs/apk/release/android-minified-consumer-release-unsigned.apk"
python3 spikes/android-minified-consumer/check.py verify \
  --core "$VERIFIED_CORE_AAR" --apk "$APK" --build-tools "$SDK_VIEW/build-tools/36.0.0" \
  --mapping "$MAPPING/mapping.txt" --configuration "$MAPPING/configuration.txt" \
  --usage "$MAPPING/usage.txt"
```

The verifier reads actual DEX method **declarations**, mapping and
configuration, not mere DEX string-pool matches. It requires the
12 native signatures and native flags on the exact JNI class, both
public one-String exception constructors used by C FindClass/ThrowNew,
manifest entry and exactly matching AAR consumer keep rules. Production
JNI transports primitive/array packet values, not Kotlin data-class
constructors or callbacks; the separate JNI test callback code is
not packaged. Other SDK classes must be obfuscated and present, SDK
removals recorded, and the ordinary non-native Kotlin wrapper's
observed optimized signature reduced while native ABI stays unchanged.
This last check is an exact pinned-toolchain smoke observation, not a
general guarantee that future R8 optimization must choose the same
method shape. No runtime claim is made from static DEX evidence.

## Actual local observations

- Local macOS ARM64, AGP9.2.1 R8 **9.2.14**, Kotlin2.5.0,
  Gradle9.8.0, existing isolated SDK36/host JDK21. The actual
  `minifyReleaseWithR8` task emitted **12 R8 warnings**, all Kotlin
  metadata parse warnings (newer Kotlin metadata than this R8).
  Prior #141 debug consumer had 653 D8 warning lines including 329
  unexpected Kotlin metadata rewriting warnings; that is separate
  debug evidence, not the R8 count. No suppression or metadata
  compatibility fix, and no release/runtime assurance from success.
- Normal assembly failed on uncached lint tool only; packaging-only
  invocation succeeded (40 tasks: 2 executed, 38 up-to-date). The
  actual R8 output was retained from the first minification task and
  used by the unsigned package. No lint dependency acquisition.
- Exact previous #133 core AAR SHA256
  `24a77ff8299cae6b6a1bbbfc94e9804b4a2b823193c1867722115168c58042ff`,
  #141 common AAR SHA256
  `222c1623da036cf90937a1ac7e7d54cd8c4523e6742dcba7f4dcee9e7fc11cab`
  and Latin AAR SHA256
  `bf77fd838a51e95cd4dae5b1518ef17c4f7c4c8faace3dcad318f9c327f1f1f1`
  reused without rebuilding. No claim of a fresh core producer.
- Actual R8 mapping: JniBindings, NativeProtocolException,
  NativeLimitException and MinifiedProbe remain exact; ModelStore
  becomes `wd`, AndroidModelFs becomes `p`, JniSession becomes `q8`
  and those classes actually exist in DEX. `usage.txt` includes removed
  SDK classes/members. Non-native createSession wrapper now has
  residual signature `(JI[BI)J`; actual native
  createSessionWithContext remains `(JI[BI[B[B[BF)J`. Existing AAR
  narrow keep rules byte-match the repository and occur in actual
  R8 configuration. No additional keep rules were needed for these
  observed static signatures.
- Exact selected Latin/VAD/LID compressed assets (38,016,698 bytes),
  pinned public English PCM482560 bytes, original notices/sidecars,
  no unselected model. Actual dual JNI payloads byte-identical to
  the reviewed AAR, stored/aligned at 16KiB offsets 180224 and 1949696,
  actual `zipalign -c -P 16 -v 4` passes. `aapt2 dump permissions`
  reports package only; manifest is instrumentation-only. No signing
  block or v1 signature entries; actual `apksigner verify --verbose`
  returns 1 (DOES NOT VERIFY, Missing META-INF/MANIFEST.MF) as expected
  for the unsigned artifact. No signing credential used.
- Two model-free verifier tests pass, including renamed, missing,
  duplicate, altered-signature or non-native methods and missing
  String constructor refusals. Actual scratch prepare copied source
  and exact PCM/NOTICE bytes matching the built source.

| Actual artifact | Bytes | SHA256 |
|---|---:|---|
| unsigned release APK | 42550671 | `4d41f9ab8889e20e6ac393d0334a99efdccc53b5b2037e0cc924f8b2149ce4b1` |
| classes.dex | 361896 | `17c56365bcf316048f50a0460cc949116e5b6f0e24bfc13b4eb6f86c602b56f0` |
| mapping.txt | 2417947 | `f2389e902b8e7df14182b0069e80079528edba630772e859d30c3441eff6bfb8` |
| configuration.txt | 11776 | `042e443832f2d05e010c8aeb58fd9b7ed621867418396df6d85aa20fdbf702b4` |
| usage.txt | 833076 | `a5de753ac4687416f246e6bb9b4021c0022e3b060a03cc6005e94497a32e661a` |

No ADB, emulator, device, microphone, private recording, new assets or
downloads, raw artifact/model upload, publication/tag/release or public
support claim. #19/#22 stay open, including actual minified runtime,
lint, metadata toolchain compatibility, devices and distribution.
