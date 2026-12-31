# G2-06 Android runtime validation (test-only internal friend harness)

This independent debug app consumes the **actual final staged #18 AAR**
via its Maven root coordinate. It is not a public SDK, not a release,
not a second producer or a microphone/permission integration. No model,
audio or reference payload is embedded in the APK; authorized fixed
local fixtures are transferred only to a designated validation device's
app-private files. The current harness keeps strict same-mode C
reference checks, logs actual differences and continues independent
phases before returning an explicit failure if any mismatch occurs.

The #19 required real targets are x86_64 Android emulator and physical
arm64 device. The supplemental isolated arm64 16KiB emulator on this
Mac does not replace either. Do not use personal devices/AVDs, download
system images, enable recording or install global software without
explicit owner authorization. See evidence for measured results and
limitations.

## Source-free build

Use pinned tools and existing isolated dependency caches from
[G2-05 package check](../g2-05-android-consumer/README.md). The validated
coordinate is org.tinyasr.g2check:tinyasr-kmp:0.0.1-g2-05;
the final AAR SHA256 is
ba89bba861bc3855b708d25c505b3d07db3aa619c87e4ece456d4beee8f452e2.
Reproduce its unsigned stage with the G2-05 instructions; do not use
the raw AAR. Verify stage checksums. No global MavenLocal or remote
publication.

    work=$(mktemp -d /tmp/tinyasr-runtime.XXXXXX)
    # From repository root. Set staged to the previously verified full
    # local final Maven directory and cache to the isolated Toolchain
    # .m2.cache containing the exact pinned compiler/dependencies.
    staged=/path/to/final/staged-repository
    cache=/path/to/isolated/Kotlin/.m2.cache
    aar="$staged/org/tinyasr/g2check/tinyasr-kmp-android/0.0.1-g2-05/tinyasr-kmp-android-0.0.1-g2-05.aar"
    python3 spikes/g2-06-android-runtime/compile-harness.py --aar "$aar" --maven-cache "$cache" --android-jar "$ANDROID_HOME/platforms/android-36/android.jar" --java "$JAVA_HOME/bin/java" --output "$work/compiler"
    cp -R spikes/g2-06-android-runtime "$work/app"
    cd "$work/app"
    gradle --no-daemon --offline -Duser.home="$work/isolated-home" -Pandroid.builder.sdkDownload=false -PfixtureRepo="$staged" -PharnessJar="$work/compiler/runtime-harness.jar" assembleDebug
    apk="$work/app/build/outputs/apk/debug/g2-06-android-runtime-debug.apk"

The script checks exact AAR SHA, extracts the nested Android code JAR
for the explicit pinned Kotlin2.5 JVM compiler friend path; the normal
no-friend compile must fail visibility. No production source copied,
no suppressions or public seam. The separate test-only harness JAR is
then included together with the ordinary AAR root dependency in actual
AGP debug app. No Rust/Cargo or NDK needed by this consumer; preserve
the G2-05 isolated SDK view and normal dependency cache. Run
G2-05 verify-apk.py and build-tools36 zipalign on the resulting APK.
Kotlin2.5 D8/R8 metadata warnings remain explicitly known; no compiler
version change, minification, broad keep or warning suppression.

## Approved fixture preparation

From repository root:

    python3 native-build/jni/prepare-smoke.py --models /path/to/authorized-existing-verified-cache --output "$work/smoke"
    mkdir "$work/reference"
    cp spikes/g1-01/results/{en,zh,yue,silence,en-repeat}.jsonl "$work/reference/"

The preparer verifies compressed and decoded model hashes from the
locked source. App reads ONLY its fixed app-private files/smoke
directory, verifies all decoded model, PCM and five reference hashes
itself before opening native runtime. Public FLEURS fixture derivatives
retain [attribution and separate licenses](../../tests/fixtures/NOTICE.md).
Never include model weights or audio in the APK or commit these files.

## Supplemental, fresh isolated emulator only (Mac runner)

The actual preinstalled image here is
system-images;android-36.1;google_apis_playstore_ps16k;arm64-v8a.
Check installed image availability and choose a new isolated AVD home,
never list/use a user's existing AVD. The following is a pattern
for a dedicated scratch validation shell; choose and verify free
loopback ports, using neither the default adb server nor someone's
existing emulator. Keep the long-lived parent shell running and trap
cleanup of only its exact child PIDs. Escape shell args appropriately.
Disable USB, mDNS and automatic emulator discovery before starting adb
(ADB_USB, ADB_MDNS, ADB_EMU; see [AOSP adb server initialization](https://android.googlesource.com/platform/packages/modules/adb/+/refs/heads/main/client/main.cpp)). Connect only
the known newly launched emulator TCP port, no devices query.

    # JAVA_HOME, ANDROID_HOME and ANDROID_SDK_ROOT set to existing installs.
    mkdir "$work/home" "$work/avd" "$work/android-user" "$work/emulator-home" "$work/tmp"
    export HOME="$work/home" ANDROID_AVD_HOME="$work/avd" ANDROID_USER_HOME="$work/android-user" ANDROID_EMULATOR_HOME="$work/emulator-home" TMPDIR="$work/tmp"
    unset ANDROID_SDK_HOME
    export ADB_USB=0 ADB_MDNS=0 ADB_EMU=0 ADB_LOCAL_TRANSPORT_MAX_PORT=5554 ADB_MDNS_AUTO_CONNECT=""
    export ANDROID_ADB_SERVER_PORT=15039 ADB_SERVER_SOCKET=tcp:127.0.0.1:15039
    # Example ports: verify 15039/5590/5591 are free with loopback bind first.
    printf 'no\n' | "$ANDROID_HOME/cmdline-tools/latest/bin/avdmanager" create avd -n tinyasr_g2_06_run -k 'system-images;android-36.1;google_apis_playstore_ps16k;arm64-v8a' -p "$work/avd/tinyasr_g2_06_run.avd"
    adb="$ANDROID_HOME/platform-tools/adb"
    "$adb" -L tcp:15039 server nodaemon >"$work/adb.log" 2>&1 &
    adbp=$!
    trap 'kill "$adbp" 2>/dev/null || true' EXIT
    "$ANDROID_HOME/emulator/emulator" -avd tinyasr_g2_06_run -port 5590 -no-window -no-audio -no-boot-anim -no-snapshot -no-snapshot-save -gpu swiftshader_indirect -memory 4096 -cores 4 >"$work/emulator.log" 2>&1 &
    emup=$!
    trap 'kill "$emup" 2>/dev/null || true; wait "$emup" 2>/dev/null || true; kill "$adbp" 2>/dev/null || true; wait "$adbp" 2>/dev/null || true' EXIT
    # Confirm both PIDs own their loopback listeners before connecting:
    lsof -a -p "$adbp" -iTCP:15039 -sTCP:LISTEN
    lsof -a -p "$emup" -iTCP:5591 -sTCP:LISTEN
    "$adb" -H 127.0.0.1 -P 15039 connect 127.0.0.1:5591
    # Repeat only this explicit serial check until sys.boot_completed=1.
    "$adb" -H 127.0.0.1 -P 15039 -s 127.0.0.1:5591 shell getprop sys.boot_completed
    python3 /path/to/repo/spikes/g2-06-android-runtime/run-ephemeral.py --adb "$adb" --server-port 15039 --emulator-port 5590 --adb-pid "$adbp" --emulator-pid "$emup" --avd-name tinyasr_g2_06_run --apk "$apk" --smoke "$work/smoke" --reference "$work/reference" --output "$work/runtime"

Runner checks loopback ownership and fresh AVD commandline, explicit
emulator serial and boot state, no defaults or device enumeration;
transfers fixtures through run-as into app-private files, launches
native runtime and sends Home/resume only on that serial after logged
handshakes. The harness reports FILE/LIVE timed units against the
same C mode, actual event counts and LID, repeated same-device result,
raw production JNI C packets, tail/Replace/EOU, ownership/cancel/close
and 3 real Activity stop/start cycles with closed old leases and
reopened successful same-device FILE result. PSS/native heap samples
are empirical observations, not proof of leak-freedom. It saves an
explicit FAIL when strict reference mismatch remains. Host records
private app report and raw event JSONL; no general system log dump.
On error the runner still captures its own app report. Parent shell
trap shuts down only the children it started.

For the required actual x86_64 emulator use an explicitly isolated
supported x86_64 host and installed image; for actual physical arm64,
owner must identify and authorize a dedicated test device and scoped
adb access first. The same APK has both ABIs, but do not claim either
runtime merely from installing it on a different ABI. A physical
device needs the same explicit app-private provisioning and actual
lifecycle transitions; the Mac loopback emulator runner intentionally
cannot address it.

## Optional same-device direct C diagnostic

On the disposable ARM64 emulator, link the existing G1-01 reference.c
against the independently verified attested Android archive using the
pinned NDK aarch64-linux-android23-clang, -std=c11
-D_POSIX_C_SOURCE=200809L -fPIE -pie, 16KiB page-alignment flags and
system libraries -ldl -llog -lm. This is a supplemental diagnostic,
not an SDK artifact. Use only the owned serial and a new private test
directory on that disposable emulator. The dedicated runner
run-direct-c.py verifies the reference executable hash and all selected
approved model/VAD/LID/TinyPar/PCM bytes before transfer, verifies
device hashes, supports all five cases and records each G1 JSONL.
Example (same owned adb/emulator shell and existing attested archive):

    archive=/path/to/build/tasks/_tinyasr-kmp_nativeAndroidArm64@tinyasr-build/native
    python3 native-build/build.py build --target android-arm64-v8a --output "$archive" --verify-only
    clang="$ANDROID_NDK_HOME/toolchains/llvm/prebuilt/darwin-x86_64/bin/aarch64-linux-android23-clang"
    "$clang" -O2 -std=c11 -D_POSIX_C_SOURCE=200809L -fPIE -pie -I "$archive/include" spikes/g1-01/reference.c "$archive/libtinyasr.a" -Wl,-z,max-page-size=16384 -Wl,-z,common-page-size=16384 -Wl,-s -ldl -llog -lm -o "$work/direct-c-android"
    # Only an owned isolated emulator; supply actual binary SHA from known link.
    python3 spikes/g2-06-android-runtime/run-direct-c.py --adb "$adb" --server-port 15039 --emulator-port 5590 --adb-pid "$adbp" --emulator-pid "$emup" --avd-name tinyasr_g2_06_run --binary "$work/direct-c-android" --binary-sha 9824101814c22be760c30c55728939ef5e43acfc52f96f035cf7ccc2f4f63cd5 --smoke "$work/smoke" --output "$work/direct" --cases en zh yue silence en-repeat
    python3 spikes/g2-06-android-runtime/compare.py --raw "$work/runtime/raw-events.jsonl" --direct "$work/direct" --mac "$work/reference"

The comparator intentionally exits nonzero for the observed strict
cross-host mismatch; --report-only preserves the same report without
using the exit code as acceptance. Raw JSON string payloads are saved;
packet comparisons mean exact parsed JSON content, not lexical white
space. Only the direct C three rounds use its existing explicit
single-thread setting and round2 TinyPar; equality is measured. Its Linux
ru_maxrss value is KiB despite the historical peak_bytes key.
No user data or separate physical device, no desktop result substituted.

## Full call schedule (v2, offline preparation)

See [strict-schedule evidence](../../docs/evidence/G2-06-strict-schedule.md).
The original logs and comparator remain unchanged. Re-check the
historical evidence offline (expected exit 2, incomplete):

    python3 spikes/g2-06-android-runtime/strict_compare.py --historical

Future authorized runtime runs additionally emit
`raw-schedule-v2.jsonl`, with every actual FILE push/next/finish
including void and drain-null results, every LIVE push/finish,
call index, phase, start/count/end frame positions, and original JSON
packet string. An interrupted retrieval must not be sealed. The old
raw-event file is retained for comparison.

For a future dedicated authorized device, substitute
`spikes/g2-06-android-runtime/reference-v2.c` in the link command
above, use the corresponding attested ABI-specific archive and
compiler, and supply the hash of that actual executable. Add
`--full-trace` to the existing explicitly scoped direct-C runner,
with `--cases en zh yue silence en-repeat`. It writes one full trace
per case. Concatenate in exactly this order, never mixing runs:

    cat "$work/direct"/direct-v2-{en,zh,yue,silence,en-repeat}.jsonl > "$work/direct-v2.jsonl"

A separate fresh Mac ARM64 direct-C reference must use the same v2 C
source and attested Mac archive, fixed inputs, CLI model/VAD/LID/TinyPar/
PCM/language/fixture arguments, and order. Do not retrofit legacy
missing calls into a v2 trace. Preserve actual independent LID,
repeatability, lifecycle and other runtime logs; this comparison
does not replace those acceptance tests.

For each actual trace, independently verify the actual run identity,
device architecture/page size, successful retrieval, input/device
hashes (including derived `pcm/en-repeat.f32le`), binary provenance,
and retain the corresponding logs. Create an actual verified hash
table JSON with the logical keys and values described by
`strict_compare.INPUTS`; it must represent measured inputs, not a
copy of the expected pins. Seal each trace offline (example JNI role):

    spike=spikes/g2-06-android-runtime
    python3 "$spike/seal-trace.py" --trace "$work/runtime/raw-schedule-v2.jsonl" --artifact "$apk" --role jni --run-id "$jni_run" --device-id "$device_id" --arch arm64-v8a --page-size 16384 --kind observed --verified-inputs "$work/jni-input-sha.json" --output "$work/jni-manifest.json"

Repeat for direct (actual direct-C executable, same device identity and
architecture/page size) and mac (actual Mac executable, distinct device
identity, arm64, actual page size). These declarations bind local trace
and artifact hashes, but are **not** cryptographic hardware or run
attestation. An independent reviewer must verify the observations and
the artifact actually used. Then:

    python3 "$spike/strict_compare.py" --jni "$work/runtime/raw-schedule-v2.jsonl" "$work/jni-manifest.json" "$apk" --direct "$work/direct-v2.jsonl" "$work/direct-manifest.json" "$work/direct-c-android" --mac "$work/mac-v2.jsonl" "$work/mac-manifest.json" "$work/direct-c-mac" --receipt "$work/strict-receipt.json"

Packet validation follows the production default event/unit/depth and
UTF-16 text budgets, finite time/EOU semantics and transport byte cap.
Even identically malformed traces are invalid evidence. Exit 0 means
the comparison passed, 1 means a comparison mismatch,
2 means invalid or incomplete evidence. Synthetic manifests are
explicitly not runtime evidence. The receipt records every call's
raw SHA256 plus full schedule digest and exact final units. Same-device
checks complete schedule and exact parsed JSON packets, with lexical
byte equality reported separately; cross-host final units remain
strict (no increased tolerance), with full raw schedule equality
diagnostic only. No comparison alone closes #19.

Offline C writer regression in the existing common CI lane:

    python3 spikes/g2-06-android-runtime/test-reference-v2.py --synthetic-header

This compiles the same trace producer with a deliberately minimal,
test-only declaration fixture and inert stub, using preinstalled clang
and ASan/UBSan; no models, upstream fetches or real ABI proof. For the
separate authorized local exact-header test, use `--header
/path/to/pinned/include/tinyasr.h`, which verifies the upstream SHA256.
Never include the synthetic header or stub in production/native builds.

For the still-unverified physical ARM64 leg, see the separate
[dedicated handset preparation and approval gate](PHYSICAL.md).
This is an offline-only checker and guarded prospective operator
runbook; it does not remove or bypass the emulator-only guards.


## Separate cross-platform quality diagnostics (draft, no acceptance)

The owner approved strict same-device C/JNI full V2 transport parity
and separate cross-platform quantified quality evaluation on
2026-12-31 13:46 UTC+08. The concrete corpus, thresholds and holdout
protocol are still a proposal; do not weaken or replace the existing
strict comparator yet. Existing #67 cross-host mismatch and missing
physical ARM64/x86 runtime remain blocked.

From this spike, run the fixed historical-only diagnostic into a
fresh private scratch file:

    work=$(mktemp -d /tmp/tinyasr-quality.XXXXXX)
    python3 quality_diagnostics.py --output "$work/quality.json"
    python3 -m unittest test_quality_diagnostics

The CLI verifies fixed historical evidence/checksum/fixture manifest
pins, actual historical input hash records and locked Mac references.
It emits per-case raw and normalized human/other-host scores, exact
unit alignments, event diagnostics and per-language/condition
pooled + macro rates; silence and repeated-clip stress are separate.
Success means only the *offline diagnostic* ran; formal V2 and human
timing remain NOT_MEASURED. The report contains text derivatives,
CC BY-SA 4.0 with [attribution](results/NOTICE.md); retain locally,
do not commit or upload raw report. See the
[corpus/metric proposal and actual observations](../../docs/evidence/G2-06-quality-protocol.md).
No policy, real-device, acceptance or support claim.


### Metadata-only corpus calibration preparation

Owner approved the corpus sizing and clean/noisy WER/CER as
calibration goals only (2026-12-31 14:01 UTC+08). No new audio,
speaker counts, actual result, finalized threshold or holdout
approved. Use the existing pinned G0-04 **metadata only**:

    work=$(mktemp -d /tmp/tinyasr-prereg.XXXXXX)
    python3 corpus_prereg.py --api /path/to/already-verified/fleurs-pinned.json --card /path/to/already-verified/fleurs-card.md --tsv-dir /path/to/already-verified/dev-tsvs --output "$work/metadata-plan.json"

The actual fixed local FLEURS card/API + three dev TSVs produce
36 candidate rows with source locators/hashes, no raw transcript,
identity guesses or audio. Inspect rights/content and obtain separate
authorization before any new acquisition. Test TSV/audio never
read. A future locally prepared versioned **declared draft** manifest
can be checked structurally (schema documented in evidence):

    python3 corpus_prereg.py --validate-draft "$work/draft.json" --output "$work/draft-structure.json"

This cannot attest speakers/rights/actual bytes, observe a run, or
approve acceptance. All new manifest tests use synthetic data. See
[metadata/rights/size evidence and blocked gates](../../docs/evidence/G2-06-corpus-prereg.md).
