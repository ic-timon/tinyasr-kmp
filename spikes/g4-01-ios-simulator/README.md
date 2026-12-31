# Isolated iOS simulator SDK execution probe

Closes #36 (SDK simulator execution gate only). Related #42 for the unresolved normal application launch/integration. The owner approved an isolated simulator-only SDK test on
2026-12-31 20:49 UTC+08. No personal/default simulator set or physical
iPhone/iPad, new runtime, permissions, microphone, playback, signing
identity, upload or public distribution. Actual existing public PCM
fixture and pinned model resource files only.

## Build

Use current actual iOS simulator SDK build as in
[the iOS compile/link gate](../../docs/evidence/G4-01-ios-public.md),
with explicit existing isolated Kotlin bootstrap/cache/JDK and Rust
toolchain, no external network. Fresh scratch-only native source
preparation and build:

```sh
python3 native-build/build.py prepare --source "$PINNED_SOURCE"
./kotlin --shared-cache-dir="$ISOLATED_KOTLIN_CACHE" \
  build -m tinyasr-kmp -p iosSimulatorArm64 --build-dir="$CORE_BUILD"
python3 model-packs/apple/packs.py build --core-build "$CORE_BUILD" \
  --cache "$ISOLATED_KOTLIN_CACHE" --konanc "$PINNED_KONANC" \
  --models "$VERIFIED_MODEL_DIRECTORY" --output "$PACK_STAGE" \
  --target iosSimulatorArm64
python3 spikes/g4-01-ios-simulator/prepare.py --stage "$PACK_STAGE" \
  --konanc "$PINNED_KONANC" --pcm "$FIXTURES/pcm/en.f32le" \
  --output "$PRIVATE_WORK/app-build"
```

Use the existing private Apple pack layout (common VAD/LID/TinyPar,
Latin), not a new public model distribution or model acquisition.
App uses actual current public SDK/cinterop and distinct simulator
target, no producer/friend sources. The app does not request permissions,
does not save a recording or transcript and only writes aggregate
outcomes in its own app data directory. A blank UIKit window is only
for application lifecycle, no host Simulator GUI is opened.
App code is signed ad-hoc locally without a signing identity.
Link and verify Mach-O platform7 ARM64/minimum15 before any runtime.

## Explicit simulator ownership

The following are instructions for a separately owner-authorized new
project-only simulator set, not an automatic or default runtime test.
Use only an already installed compatible runtime and never omit
`--set` or use `booted`, all or a personal device.

```sh
WORK=$(mktemp -d /tmp/tinyasr-ios-sim-proof.XXXXXX)
WORK=$(cd "$WORK" && pwd -P)
mkdir -m 700 "$WORK/devices"
xcrun simctl --set "$WORK/devices" list runtimes --json > "$WORK/runtimes.json"
xcrun simctl --set "$WORK/devices" list devicetypes --json > "$WORK/types.json"
xcrun simctl --set "$WORK/devices" list devices --json > "$WORK/initial-devices.json"
# Verify the device list is empty, existing iOS 27.0 is available,
# and the iPhone-17 type is supported before continuing.
xcrun simctl --set "$WORK/devices" create "TinyASR SDK Isolated" \
  com.apple.CoreSimulator.SimDeviceType.iPhone-17 \
  com.apple.CoreSimulator.SimRuntime.iOS-27-0 > "$WORK/owned-uuid"
xcrun simctl --set "$WORK/devices" list devices --json > "$WORK/created-devices.json"
python3 spikes/g4-01-ios-simulator/run-owned.py \
  --work "$WORK" --app "$WORK/app-build/TinyAsrSDKProbe.app"
```

Only that newly created exact UUID may boot/install/launch and
terminate/shutdown. No erase/reset/delete, permission commands or broad
app inventory. The runner verifies the creation receipt, app digest and
ad-hoc signature, scoped app data container, and polls only a new
private aggregate receipt for bounded time. On the specifically observed
launch no-handle error it can observe the existing process receipt,
not retry another launch. Finally shutdown the explicit owned UUID.
A standalone fallback (`prepare-cli.py`, `run-cli.py`) also verifies
the same SDK leaf and exact existing installed application resources,
and uses one explicit `simctl --set <owned set> spawn <owned UUID> ...`
instead of UIApplication launch. It is **not** a normal iOS app launch
or proof of sandbox enforcement. After the authorized install and
confirmed shutdown:

```sh
python3 spikes/g4-01-ios-simulator/prepare-cli.py \
  --app-build "$WORK/app-build" --output "$WORK/cli" --konanc "$PINNED_KONANC"
python3 spikes/g4-01-ios-simulator/run-cli.py \
  --work "$WORK" --app-build "$WORK/app-build" --cli "$WORK/cli"
```

For an independently authorized exact-UUID rerun, optionally use a new
`--attempt independent-review` namespace to exclusively create a new
private subdirectory in the owned app data root and keep previous
receipt/store; never delete/reset or overwrite the previous test data.
The original run used the default root; the separate repeat namespace
has not been executed by the implementer.

## Actual build and runtime evidence

Host macOS ARM64 27.2.1 (26B131), Xcode27.2 (27B52), existing iOS 27.0
runtime and iPhone-17 type; Kotlin Toolchain0.15/Kotlin2.5.0, pinned
Rust1.98.0. The initial offline build failed at JDK25 provisioning
due to network denial; reused exact existing private provisioning
state, no new download. Current simulator archive freshly produced
known input key
`fa79da67933efcb28cb35da102a797d21c137aac3c17f51f211d6b57b3cc6288`,
21,747,576B SHA256
`c59a416ac58aca1417ab37df5e48f6cc19295507fb2630ff4a353aaeb605202c`.
Current core and cinterop compile/link passed:
core KLIB 395567B SHA256
`4ee55734f05948076eb6826a6d3c34fc9c45ec4b08f779ca96ea68a16b8d8b24`;
cinterop KLIB 7310162B SHA256
`ce5b2e3d7d6d1cb0d86a87c994f1840fc48df9c29d092c552704af5f4a97a728`.
Actual source-free app platform7, ad-hoc verified, executable
7557568B SHA256
`723739843aa12230832731944c941ec60d38f122c50b60edf52331a568a5d565`.
Standalone source-free simulator executable 7199184B SHA256
`6ad66a62bad3ff902a4299fd9816464fa18e9ebf092501fb33ffcb855a5e5415`.

English fixture 482560B / 120640 frames SHA256
`06cc04ae48489b7b21000a2c3bfb6f21d687757791824dd16a5288998aaeed3f`;
model compressed input SHA256 per exact upstream.lock:

| Model | Bytes | SHA256 |
|---|---:|---|
| Latin | 32201841 | `7f2dcfcf16abd076769291aff538afa48ae08697c1ec69b90c7b9896f28b2e20` |
| VAD | 1936861 | `4f4fd094f7d05a852d037c5c190c91fd2c0b87047f4f788da63ad7322e7fbc13` |
| LID | 3877996 | `40237963d6012b31ac8a62a3efe887f0a1a1a07ed6dd99bf0b3e48b739029876` |
| TinyPar | 714826 | `cc84c450dd4e4fd84932e09f1e4154cced22ce2026a2e949d26ceeca072a4d50` |

Model source verifies compressed and decoded pins on installation.
Fixture attribution [NOTICE](../../tests/fixtures/NOTICE.md).

The new explicit device set was empty before creation; one project-owned
iPhone17 UUID was created (0575E1C3-288C-41E7-858D-72EE114A9AA1).
All simulator commands used that set/UUID, not the default set.

Actual UIKit attempts: owned boot and exact local app install succeeded.
Two launches returned NSPOSIXErrorDomain code3 (“No such process”,
launch did not return a process handle nor launch error). A final
owner-approved same-UUID launch returned a PID but the bounded 120-second
private receipt poll timed out. All attempts ended with the exact
simulator confirmed Shutdown. No UIKit application inference result
was observed; this is not a full iOS application integration success.

The already linked standalone source-free iOS simulator program was then
run once via explicit `simctl --set <owned set> spawn <owned UUID>`, using
only the existing installed project app bundle and its own data
container. It reverified installed model/PCM pins, then actual
ModelStore installation and public SDK tasks on the installed iOS runtime.
Process exit 0, exact aggregate result:

```
PASS abi=10 fileUnits=17 liveUnits=17 autoExact=true cancelNoTerminal=true reuseSilence=true closed=true
```

The FILE and LIVE C inference paths genuinely ran in the ARM64 iOS
simulator; Auto LIVE matched exact same-mode timed units, cancellation
had no successful terminal, silence reuse succeeded, post-close was
typed Closed. No microphone or permission API, no transcript or raw
recording persisted; only known public fixture resources and aggregate
receipt. Exact owned simulator shutdown verified after this process.
Standalone simulator execution is not a successful UIKit application
launch or an iOS app sandbox enforcement test. Physical iPhone/iPad,
audio permission/capture and formal release remain untested/separate.
