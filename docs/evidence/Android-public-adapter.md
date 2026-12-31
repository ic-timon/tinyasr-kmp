# Android public adapter and ordinary Kotlin APK (Related #22 / #19)

Compile/package-only; Android physical ARM64 and x86_64 real inference,
minSdk device behavior, matching direct C transport and normal release
gates remain open. No device discovery, ADB, emulator, app launch,
microphone, permission request, model download or remote publication.

## Implementation

Actual Android public local model factory uses the existing packaged
`AndroidTransport`/JNI admission and owned model/session lifecycle.
LID, Auto/catalog, context, optional TinyPar and PCM tasks use the same
common code; no duplicated recognition policy. ModelStore uses
`android.system.Os` lstat/fstat/NOFOLLOW, exclusive 0700 directory /0600
file creation, JCA SHA-256, and the same JDK `Inflater` implementation
shared by Android/JVM. Native physical host file/URI authorization remains
the app's responsibility. Stable private physical tree required; no
hostile concurrent-replacement protection claim. No API26 java.nio.file.
Checked local SDK36 `data/api-versions.xml`: Os APIs including remove
are API21; O_CLOEXEC field API27, guarded on SDK>=27. Actual API23 device
compatibility is still unmeasured. Explicit host transport only for
optional downloads; no new dependency/version.

The SDK public Flow API now explicitly exports existing coroutine-core
1.10.2 via Toolchain `exported: true`. Observed raw publication changed
only root metadata/Android/JVM/Wasm API variant dependency, corresponding
four platform leaf POM coroutine scopes runtime→compile; Native API
already carried it. Strict graph/POM verifier now requires exact new
semantics, not weaker checks. Actual missing API dependency mutations
on four variants rejected; POM wrong scope negative and existing strict
unit tests passed (9/9). No new producer system or public registry.

## Actual offline build and independent consuming app

Mac ARM64 27.2.1 (26B131), Xcode 27.2 (27B52), JDK Temurin21.0.12+8,
Toolchain0.15.0/Kotlin2.5.0, Rust1.98.0 pinned isolated clone,
NDK28.2.13676358 API23 linker, SDK36/build-tools36.0.0.
Actual scratch producer from committed source (only isolated publishing
metadata added), network denied: existing `native-build/build.py prepare`
pinned source and `./kotlin --shared-cache-dir=<isolated> publish mavenLocal
-m tinyasr-kmp --build-dir=<scratch>` into new scratch MavenLocal, followed
by exact `native-build/android-package.py stage` as in [G2-05](G2-05.md).
All four configured targets compiled for local stage, no other runtime
claim. Strict 106 final files checksums verified; SHA256SUMS SHA256
`e5d47867a7e06d3d3f5eced154bf24ccca22a4b8c489538ce0b63fff24a1a22a`.
Actual final AAR 2,283,502 bytes SHA256
`a5d09645d94fad2ef57ed67701281d022d0a629a267c468fa336bc6fc8611676`;
API export changed metadata, AAR bytes unchanged. Existing attested
static archives and JNI 12-export allowlist; both ELF four PT_LOAD
alignments 16384. No global MavenLocal.

Ordinary [Android Kotlin sample](../../spikes/android-public-consumer/README.md)
AGP9.2.1 built-in Kotlin, KGP2.5.0, Gradle9.8.0, D8/R8 9.2.14;
only SDK coordinate, no explicit coroutine compile dependency after
export, no friend path/producer sources. Producer/build moved aside,
disposable SDK view without NDK/Cargo/Rust, isolated cached dependencies.
Actual clean `gradle --no-daemon --offline -Duser.home=<scratch>
-Pandroid.builder.sdkDownload=false -PfixtureRepo=<final> assembleDebug`
36/36 tasks executed, including compileDebugKotlin, exit0. Network denial
except localhost Gradle lock/daemon. Scratch debug signature only.
Actual final corrected sample APK 5,866,820 bytes SHA256
`61eead20b792c4086b21e24f9f0fc0695d8d529e7d098eb025fdf710cead8588`.
Review correction `faa102bc5cb901770f329f2fe6abb27da78ada4c` reopens a
verified installed revision on subsequent clicks; only ModelMissing falls
back to the existing exclusive install, never overwrite/repair. Earlier
first-use-only sample APK was 5,866,806 bytes, SHA
`f07e2b6157989e4b16dc53d7f2c8e75ccc8c88085bcf5fd682140e7899fa7fe0`.
Corrected independent clean build 36/36 tasks again, unchanged staged AAR
and native payloads; rerun behavior prepared, not device-observed.

| ABI | Exact shared SHA256 | APK stored data offset |
|---|---|---:|
| arm64-v8a | b12b4feb89f348af5295f8b28d8eaa7dc91de6c4f5169d6956ebc60d254db256 | 1900544 |
| x86_64 | aac7841095f2d5a974f276a51694ab7df900211cbab37bea1a8c6b4691a8f2f5 | 3670016 |

Existing verify-apk.py and zipalign -c -P 16 -v 4 pass. Actual DEX
includes MainActivity, AndroidModelFs, PlatformModel, ModelStore, shared
Inflater, AndroidRuntime and JNI; no JVM runtime, weights or test hooks.
aapt2 confirms min23/target36 and **no permissions**. D8 metadata rewrite
warning remains (300 on earlier successful compile, 5 on clean final
cached transform run); no suppression or minified/runtime claim.
Initial no-export compilation failed missing Flow, recovered via exact
API metadata export, not extra manual compile pin.

Common projection updated to use identical shared Inflater (77/77 actual
common and CI Python28/28 before metadata-only export, native package
unit9/9 after). Attempted Android host suite: native build/links passed
but host JUnit not run because deny-all sandbox refused Gradle local
file-lock socket. No test PASS substituted or retries beyond scope.
Actual SDK/device filesystem, model install/reopen/download and inference
runtime remain unverified on Android. Sample stages no models/PCM or
runs app automatically; future dedicated authorized device test only
uses the existing pinned public English model/VAD/LID/PCM in sample
manifest. See runbook; no #19 or #22 closure, #41 release gate unchanged.
