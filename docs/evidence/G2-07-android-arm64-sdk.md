# Actual ordinary public SDK ARM64 Android emulator (Related #19/#22)

2026-12-31, maintainer's explicit 22:38 UTC+08 approval for one new
isolated local ARM64 Android AVD using only the already-installed image.
**Supplemental actual public SDK runtime PASS**, not physical Android,
x86_64, release or full C/JNI V2 transport acceptance.

## Exact ordinary artifact

The actual independent [SDK probe APK](../../spikes/android-sdk-probe/README.md)
from #125, source-free current v2 Latin/Mandarin model pack coordinates,
no producer/friend/NDK path in consumer. 81,581,883 bytes SHA256
`4554f854964e5b31960bca53c5e228f7bf0a8a048dad5c906cc641b779e7c2f0`
rechecked immediately before device use, including exact pinned four
model assets/license sidecars, English PCM 120640 frames SHA
`06cc04ae48489b7b21000a2c3bfb6f21d687757791824dd16a5288998aaeed3f`
and fixture notice, exact verified dual JNI and 16KiB alignment,
sole instrumentation manifest, zero permissions. No rebuild,
new image/toolchain/model download, personal device, permissions, mic,
camera or audio playback. Existing #125 ordinary artifact unchanged.

## Owned target and narrowly scoped procedure

Host Mac ARM64, already-installed image
`system-images;android-36.1;google_apis_playstore_ps16k;arm64-v8a`,
package revision4. New dedicated AVD `tinyasr_sdk_probe_873ed65e3c94`
created in fresh project-private 0700 scratch with independent
HOME/ANDROID_USER_HOME/ANDROID_AVD_HOME/ANDROID_EMULATOR_HOME/TMPDIR and
generated debug keys. No default AVD or adb device enumeration, USB/mDNS
or personal SDK/cache mutation. Commands in an external-network-denied
sandbox with local loopback only; headless emulator, audio disabled,
both cameras none, no snapshots. Exact child process handles and
listener PIDs/loopback port ownership checked before each ADB action;
no generic adb selectors or default server.

The first attempt was stopped before connect/install because sandbox
denied a process-command inspection; emulator/adb exact owned children
exited -6/-15. The second same-AVD attempt stopped before install
because early explicit connect returned non-success; exact response
was not preserved, so cause unproven. Both children exited 0/-15.
One final bounded readiness retry on the **same** owned AVD (no wipe,
new device or image) used exact spawned argv/child PID and verified
listeners instead of the denied process inspection. Prior candidate
ports verified free, final dedicated server15049, console5560,
serial `127.0.0.1:5561`. Explicit connection output
`connected to 127.0.0.1:5561`; only this serial polled until actual
`get-state=device`, exact `get-serialno`, boot completed, qemu=1 and
ABI match. Actual scoped properties:

| Field | Observed |
|---|---|
| ABI | arm64-v8a |
| Android SDK | 36 |
| Release | 16 |
| qemu | 1 |
| Page size | 16,384 |

Exact `pm path spike.sdkprobe` absence confirmed before installing only
the reviewed APK (no replacement, no broad package list). Instrumentation
invoked exactly once on that explicit selector, equivalent to
`adb -H 127.0.0.1 -P 15049 -s 127.0.0.1:5561 shell -T am instrument -w -r spike.sdkprobe/.SdkProbe`
after live ownership checks. Bounded guest readiness wait and one
instrumentation timeout. No device-wide logs, raw PCM output, transcript
or capture. These are recorded commands/scope, not permission for further
or default-device execution.

## Actual aggregate receipt and cleanup

[Exact public aggregate receipt](G2-07-android-arm64-sdk-receipt.txt)
SHA256
`d7c621e5e1350eecd49c7ec11333fad242e91efeb76557026e92005a05046ea8`.
Instrumentation command returned exit0:

```text
INSTRUMENTATION_RESULT: receipt=PASS abi=10 fileUnits=17 liveUnits=17 fileAutoExact=true liveAutoExact=true cancelNoTerminal=true reuseSilence=true closed=true blobs=4 decodedBytes=93423173 markers=3
INSTRUMENTATION_CODE: -1
```

Actual ordinary public API/ModelStore via Android asset packs, FILE and
LIVE English, same-backend Auto explicit timed-unit equality, task
cancel without successful terminal, reuse with silence, scoped/repeated
close, and four verified decoded content blobs/three v2 markers. No
cross-host timing/text claim. Exact previously absent package was newly
installed by this run, then uninstalled (Success) under the same verified
owned serial/child listeners; no other package touched. Exact emulator
exit0; isolated adb child terminated -15; all three previous loopback
ports verified bind-available afterward. The isolated AVD itself was
left intact for a separately coordinated sequential independent review.

Do not count as physical ARM64 or x86_64 runtime, full V2 same-device
direct C/JNI chain, Activity background/foreground lifecycle, Android
audio/permission/route acceptance, minified or public distribution.
#19/#22 remain open. Existing larger-corpus and cross-host diagnostic
evidence does not become a new release gate; follow the owner's latest
SDK-first scope.
