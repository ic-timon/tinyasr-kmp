# G2-06 · V2 physical ARM64 offline preparation (#19)

**Related #19 only, gate remains blocked.** No actual handset, device,
adb, emulator, microphone, personal data, or system settings touched.
The actual historic ARM64 emulator and strict cross-host differences
remain unchanged. No tolerance, public interface or release change.

## Actual source-free V2 APK assembly

On this Mac ARM64 macOS 27.2.1, source exact main
`e6361dd521b7568d0d54881d7156fcd0414eacc4`. Existing JDK Temurin
21.0.12+8, Kotlin compiler 2.5.0, SDK36, Gradle9.8.0, AGP9.2.1.
Existing verified G2-05 staged Maven repository: 105 SHA256SUMS
entries passed (106 files including checksum list). Final AAR exact
`ba89bba861bc3855b708d25c505b3d07db3aa619c87e4ece456d4beee8f452e2`.

The [source-free fixture README](../../spikes/g2-06-android-runtime/README.md)
commands ran in new scratch: compile-harness exact pinned AAR and
existing isolated Toolchain Maven cache, Java compiler ordinary
no-friend visibility rejected, explicit friend compiled. Nested code
JAR `c6cf080d9702ea1e757fe6c45286cbe9ed9c0166189f7705c603031f33723c15`;
V2 harness JAR `0048a7bdb324b92ad87876da6f20805556e491c813419113a34e97e2d280dff3`
exact prior #77 build. Scratch source from git archive HEAD, no
producer-source dependency. `gradle --no-daemon --offline
-Duser.home=<scratch/home> -Pandroid.builder.sdkDownload=false
-PfixtureRepo=<existing verified stage>
-PharnessJar=<scratch/compiler/runtime-harness.jar> assembleDebug`.
First deny-all network profile refused Gradle local file-lock
socket; localhost-only socket rule + initial wrong isolated cache
failed missing AGP. Retried with existing G0-03 adapter-specific
isolated Gradle cache, SDK view without NDK; no external networking
allowed, no downloads. Actual 34/34 tasks executed, success.
Used sandbox profile `(version 1)(allow default)(deny network*)
(allow network-inbound (local ip "localhost:*"))
(allow network-outbound (remote ip "localhost:*"))
(allow network-bind (local ip "*:*"))` for local Gradle lock/daemon.
No real adb process launched. Existing cache reused only in project
scratch; no new software, global cache or release.

Debug V2 APK size **5,800,860 bytes**, SHA256
`5e487c30df098f72a312791f154a7144f4f9aa89e7d2a0e8c502465689b74adb`.
Actual `verify-apk.py <AAR> <APK>` passed: two JNI files identical to
AAR stored bytes, offsets 1,835,008 and 3,604,480 divisible by16KiB;
AndroidRuntime/AndroidTransport/JniBindings DEX classes present, no
JvmRuntime/JniTestBindings/models/native source. Native hashes
arm64 `cd40ea4006bf0141fdf4d4966ac83a8f6f79f4eeb4f14e378136a26407da31c0`,
x86_64 `43659c5637b8760a7273daf36f6d426fde7079f2c7e9339639c8f691f02bbe53`.
`zipalign -c -P 16 4` passed. `apksigner verify --verbose
--print-certs`: v1 and v2 true, exactly one scratch debug certificate
SHA256 `d19b50b54cd43f4b5dd1ee071da3e080a92f6048ab1e6d522b29da14cf263d76`;
no release signing claim. `aapt2 dump badging` debug spike.runtime,
minSdk23 target36, both ABIs, expected activity, **no requested
permissions**. 62 D8 metadata rewrite +61 metadata parsing warnings
in log; no suppressions/version change, regular/minified gates pending
as previously documented.

## Direct C and inputs

Existing #77 real linked V2 ARM64 ELF in project scratch reused
read-only, SHA256
`e436ac3a8a6c19aae790b61eb3795c401df91ca9a7c8b91076cf6ab8e7e1785b`,
1,639,952 bytes; #77 actual readelf verifies AArch64, DYN/PIE,
system linker64 and four PT_LOAD at 0x4000 alignment. Source unchanged.
Not executed, no new binary link or proof of device behavior.
Offline checker with previously prepared verified smoke/reference files
and placeholder target declared both actual APK/ELF digest matches,
16 fixture digest matches (15 pins plus derived en-repeat), no target
communication, zero claim of actual physical identity. CLI negative
controls rejected absent dedicated declaration and wrong artifact SHA. Actual local
logs and signed APK remain only in scratch; no binaries/models/audio
or device ids committed.

## Guard model and runbook

[Physical preparation](../../spikes/g2-06-android-runtime/PHYSICAL.md)
adds explicit separate user authorization gate; fixed USB serial/
transport, isolated non-default listener and owned process, geometry
checks, exact absence checks, exclusive scope, ownership interruption
and independent review. No executable real device tool: offline CLI
hashes local bytes only, pure DryGuard fake adapter models intended
read-only exact selector. Requires later reviewed operator adapter
and actual consent, cannot promote synthetic target to runtime. No
changes to existing emulator runners or strict comparator.

`python3 -m unittest -v test_physical_preflight test_strict_compare
test_validation` inside spike: 26/26 (9 new, 17 baseline). Inert fake
adb refused absent/wrong/ambiguous, wrong ABI/emulator, preexisting or
unknown resources, changed serial during or after probe/geometry/server, interruption with
uncertain ownership; exact cleanup intentions only, never commands.
Independent review found restored-target/server and interrupted
admission bypasses in the initial fake guard. Corrected single-attempt
terminal latch after any identity/geometry/server/probe loss, strict
boolean server ownership before AND after every read (including final
serial callback), no further admission on uncertain resource. Tests
cover restored serial/page/server, truthy nonboolean server ownership,
server loss inside final callback, malformed/exceptional/interrupted
probe, and unrelated new admission after uncertainty. Other confirmed
resource cleanup intention allowed only under stable identity; no
mutation commands implemented. Existing real APK evidence unchanged.
Full synthetic trace with retrieval marker, missing last or null call
rejected by same comparator. Local checker alone is not signature/
provenance proof or runtime evidence.

Required actual physical and x86_64 runtime, strict cross-host
decision and #22/#41 compatibility all remain outstanding. No claim
of formal v2 comparison, new performance measures or support.
