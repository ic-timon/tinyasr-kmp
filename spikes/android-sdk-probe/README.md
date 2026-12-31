# Ordinary Android SDK runtime probe (Related #19/#22)

Private standalone Android app, consuming **only** the selected v2
Latin/Mandarin model pack coordinates (transitive core/common) from the
existing [private Android pack locator](../../model-packs/android/README.md).
No SDK producer sources, friend paths, Rust/NDK or audio-module dependency.
An explicit Android Instrumentation component runs the SDK; there is no
launcher, Activity, background service, permission or implicit startup.
The initial #125 slice built and verified the APK without running it.
A separately authorized [actual ARM64 emulator run](../../docs/evidence/G2-07-android-arm64-sdk.md)
subsequently passed on the same exact APK. No physical/x86_64 or release claim.

The public [SdkProbe](src/main/kotlin/spike/sdkprobe/SdkProbe.kt) uses a
fresh app-private ModelStore, verifies/reuses four content-SHA blobs and
three v2 pack manifests, and exercises existing locked English PCM
(120640 frames). Runtime checks:

- ABI10, FILE English and Auto same-mode timed-unit equality; LIVE
  English and Auto same-mode exact final timed units, increasing revisions
  and single successful terminal. No predetermined Android/Mac text or
  timing equality claim; these are same-backend comparisons.
- Cancellation after first admitted PCM without successful terminal,
  reuse with silence, scoped close and repeated close.
- Fixed aggregate receipt only, e.g. a real success would contain
  `PASS abi=10 fileUnits=<observed> liveUnits=<observed>
  fileAutoExact=true liveAutoExact=true cancelNoTerminal=true
  reuseSilence=true closed=true blobs=4 decodedBytes=93423173 markers=3`.
  Failure reports fixed stage and exception type only. No transcript,
  raw PCM output, log collection or app data download is needed. Two
  minutes application-side timeout is not a hard bound on blocked native
  calls; an authorized host collector must enforce a bounded wait and
  stop only its own exact disposable package/emulator.

## Local private staging and verification

Use actual current verified v2 core and pack locator from #122, exact
existing licensed English fixture
([attribution](../../tests/fixtures/NOTICE.md)), warmed pinned AGP9.2.1 /
KGP2.5.0/JDK21, SDK36 build-tools and explicitly isolated Gradle/cache/
home/Android user directories. No new dependency/model downloads.
Compile offline with external network denial (local loopback allowed for
Gradle locks). Do not stage inside any Git checkout/worktree or publish.

```sh
python3 spikes/android-sdk-probe/prepare.py prepare \
  --fixture "$LOCKED_ENGLISH_PCM" --output "$NEW_PRIVATE_SCRATCH/app"
(cd "$NEW_PRIVATE_SCRATCH/app" &&
  gradle --no-daemon --offline -Duser.home="$PRIVATE_HOME" \
    -Pandroid.builder.sdkDownload=false -PfixtureRepo="$PRIVATE_V2_LOCATOR" assembleDebug)
python3 spikes/android-sdk-probe/prepare.py verify \
  --core "$VERIFIED_CORE_AAR" --apk "$COMPILED_APK" \
  --aapt2 "$EXISTING_BUILD_TOOLS/aapt2" --zipalign "$EXISTING_BUILD_TOOLS/zipalign"
```

Preparation validates exact fixture SHA/size before creating output and
copies only the pinned public PCM and exact NOTICE into private app
assets. Model weights are not in source or Git. The verifier reuses
existing exact selected APK model/license/JNI/DEX checks, additionally
checks fixture asset names/hash/NOTICE, no permissions, instrumentation
manifest and absence of launcher/activity/service/receiver; exact 16KiB
APK zip alignment.

## Future separately authorized isolated AVD

The dry-only [avd_plan.py](avd_plan.py) is deliberately incapable of
starting or contacting any device. It checks a fresh canonical owned
0700 scratch root, exact APK SHA, unique dedicated name
`tinyasr_sdk_probe_<nonce>`, explicit loopback ADB selector and nondefault
distinct server/emulator ports (no default fallback), and isolated
HOME/ANDROID_USER_HOME/ANDROID_AVD_HOME/TMPDIR paths. It does not create
directories, identify a running process or authorize a live mutation.

Before a real run, require separate owner approval covering this exact
project-only new AVD, existing locally installed ARM64 image, and exact
verified APK. Create only a new project-owned device under isolated
Android dirs with unique name; never query/list default/personal AVDs
or devices, use default ADB server, discover USB or other transports,
download a system image, or access microphone/permissions. Independently
verify listening PIDs, exact emulator process/name/ports, connection
serial and boot/architecture/page-size through the isolated socket.
Abort on mismatch, ambiguity, identity loss or pre-existing
`spike.sdkprobe` on that exact dedicated device. No reinstallation/
overwrite or broad app inventory. After verifying identity and explicit
authorization, install only the exact APK and invoke only its
`spike.sdkprobe/.SdkProbe` instrumentation once via the exact selector;
retrieve aggregate instrumentation result and bounded outcome, not
transcripts or device-wide logs. Terminate/shutdown only the exact owned
package/AVD/server; no personal device/data changes or wildcard cleanup.
A dry plan does not establish any of these live prerequisites.

Actual supplemental ARM64 emulator SDK run is recorded separately
[here](../../docs/evidence/G2-07-android-arm64-sdk.md); physical ARM64 and
x86_64 emulator requirements, complete same-device C/JNI V2 event-chain
parity and lifecycle/physical acceptance for #19 remain separate. This app
tests ordinary public SDK integration, not replace the [strict native
reference harness](../g2-06-android-runtime/README.md).

## Historical #125 build receipt (no runtime in that slice)

macOS ARM64 pinned existing tools, actual independent offline Gradle
36/36 tasks. APK 81,581,883 bytes SHA256
`4554f854964e5b31960bca53c5e228f7bf0a8a048dad5c906cc641b779e7c2f0`,
existing #122 actual v2 core AAR SHA256
`c08f9be27ef789a579b879ea5c63c56ef9716b96c39b7e995081fa92d90f3abf`.
Exact four selected model assets (75,265,126 encoded bytes; no TinyPar or
Cantonese) and original licenses; English PCM 482,560 bytes SHA256
`06cc04ae48489b7b21000a2c3bfb6f21d687757791824dd16a5288998aaeed3f`
with byte-exact fixture notice. Both JNI bytes exactly match verified
AAR, 16KiB payload offsets 1,933,312/3,702,784; zipalign and exact package
only permissions PASS. Manifest sole instrumentation `.SdkProbe`
(target `spike.sdkprobe`), no launchable Activity/service/receiver.
Dry validator synthetic no-write/fail-closed test 1/1 and actual APK
digest/target plan pass. No adb invocation, AVD creation/boot, actual
installation, SDK execution, device/permission or additional assets
acquired in that compile-only increment. The later actual owned ARM64
run produced FILE17/LIVE17, Auto exact both, cancellation/reuse/closed and
four model blobs; see the linked evidence. #19/#22 stay open.
