# Ordinary Apple app private SDK consumer (Closes #42 scoped private distribution gate)

One concrete standard UIKit application host, distinct from the prior
standalone iOS simulator SDK pass. Objective-C `main(argc,argv)` and
normal UIApplication/scene delegates link a small private Kotlin/Native
probe framework. The framework uses the actual public SDK KLIB,
cinterop and ordinary Apple pack binding KLIBs, not a second SDK
implementation or friend/source compile. This is a **test-only local
framework**, not a default SDK framework/XCFramework distribution
decision. Existing private KMP Maven/KLIB workflow remains unchanged.

The ObjC application invokes a background SDK bridge from the normal
UIKit delegate, writes atomic fixed aggregate stages
`HOST_STARTED`, `SDK_ENTERED`, `PASS` or `FAIL` in its own private
Documents container. Framework bridge attempts regular ModelStore,
English FILE, AUTO/exact LIVE, silence reuse and close. It does not
record/play back audio, request microphone/permissions, save recognized
text or upload models/audio. Blank scene only for UIKit lifecycle.
No host Simulator GUI launched.

## Reproduce

Current main's SDK/toolchain/native build bytes are unchanged from the
actual [current simulator KLIB proof](../g4-01-ios-simulator/README.md)
at #118; reuse its exact existing private staged leaf inputs, app
receipt, K/N compiler, resources and dependency cache, or rebuild
using that procedure. Set explicit isolated JDK/Native/cache and deny
network. Link standard UIKit host and ad-hoc simulator signature:

```sh
python3 spikes/g4-02-ios-host/prepare.py \
  --prior-app "$OWNED_PRIOR_WORK/app-final" --stage "$OWNED_PRIOR_WORK/stage" \
  --konanc "$PINNED_KONANC" --output "$NEW_PRIVATE_HOST_WORK/final"
```

The private output must be new outside all checkouts; use a
`tinyasr-ios-normal-host.*` scratch root under /tmp. The compiler
produces an ARM64 iOS Simulator dylib framework, then the standard
Xcode clang links the ObjC executable against its generated header and
`@rpath/TinyAsrHostProbe.framework/TinyAsrHostProbe` in the app's
Frameworks directory. Both Mach-O platform/minimum are checked.
Only the new framework/app are signed ad-hoc; no signing identity,
entitlements change or public distribution.

Only with maintainer-approved existing exact project-owned Simulator
set/UUID (no default, booted, all or physical selectors). The runner
checks original empty-set and created-device receipts, sole UUID and
Shutdown, exact new local app/framework digests/signature. It boots
only that UUID and checks the exact new package is absent before
install. One attempt per explicitly approved new bundle; bounded aggregate receipt poll; exact package
termination and simulator Shutdown. No uninstall/reset/erase/delete.

```sh
python3 spikes/g4-02-ios-host/run.py --work "$OWNED_PRIOR_WORK" \
  --build "$NEW_PRIVATE_HOST_WORK/final"
```

No app/mic interaction or permission settings.

## Actual evidence

Host macOS ARM64 27.2.1 (26B131), Xcode27.2 (27B52), existing installed
iOS27.0 runtime, Kotlin/Native2.5.0, current core/interop leaf from
the actual #118 build. The exact current main source tree for
`tinyasr-kmp`, native-build and toolchain/upstream pins is unchanged
from that proof. Actual ordinary application framework and executable
linked via generated ObjC header and standard clang UIKit entry:

| Artifact | Bytes | SHA256 |
|---|---:|---|
| Private simulator framework binary | 8124064 | `0860007c74cfef605303ae1749a3c175b4d9cb46fa7418d10a90c91da9dbf59b` |
| Simulator app host executable | 55536 | `351068a28d8162369ce430130d22c716aa2bcadc141f878f338416c61f971abc` |

Both thin ARM64 Mach-O platform7, deployment min15, actual app runtime
dependency `@rpath/TinyAsrHostProbe.framework/TinyAsrHostProbe`; ad-hoc
local signature verified including embedded framework. Distinct device
iPhoneOS artifact/runtime not asserted here; prior device KLIB link-only
evidence is retained separately (#104/#108). No default XCFramework.

Actual exact existing public fixture English 120640 frames / 482560B
SHA256 `06cc04ae48489b7b21000a2c3bfb6f21d687757791824dd16a5288998aaeed3f`
and installed Latin/common compressed/decoded pins as in
[the #118 receipt](../g4-01-ios-simulator/README.md), same exact resource
copies, no new acquisition. [Fixture attribution](../../tests/fixtures/NOTICE.md).
Actual normal host one scoped launch new bundle
`io.github.ictimon.tinyasr.normal-host-probe` on sole approved project
iPhone17 simulator UUID, launch PID observed. Aggregate stage
`SDK_ENTERED` proves actual standard UIKit delegate and background
bridge admission (earlier #118 UIKit entry never produced a receipt).
The app's own ModelStore created four completed content-SHA blobs and
two ready model descriptor markers (Latin/common).

Actual final receipt: **FAIL SDK IllegalStateException**. The exact
check that failed after model store installation is not proven; no
inference PASS in that first attempt, no fake successful result or assumption that the
failure is UIKit, native transport or numerical divergence. Prior
standalone actual simulator FILE17/LIVE17 remains accepted #36, not
substitute proof of this normal application integration. Exact new
package termination and owned UUID Shutdown confirmed. One separately approved follow-up used a new diagnostic bundle
identity rather than overwriting the first application/data. The
fixed labels identify bundle/store/PCM/ABI/FILE/LIVE/close checks and
report only stage and counts on failure. No recording, transcript,
threshold or underlying SDK changes.

The actual diagnostic app standard UIKit launch returned PID28782,
`SDK_ENTERED`, then this actual aggregate receipt (exit0):

```
PASS abi=10 fileUnits=17 liveUnits=17 autoExact=true reuseSilence=true closed=true
```

The successful app actually consumed the private K/N framework from
ordinary UIKit lifecycle and its own ModelStore/application container.
The earlier IllegalStateException cause is **not** established; the
second run passed with fixed stage checks/fail-fast separation and no
claimed ASR numerical or runtime fix. Both executables are distinct
test-only app identities and the first app data was preserved. Exact
termination of the diagnostic bundle and sole owned UUID Shutdown
verified.

Diagnostic artifact receipts (both thin ARM64 platform7/minimum15,
local ad-hoc signature with no signing identity):

| Artifact | Bytes | SHA256 |
|---|---:|---|
| Diagnostic simulator framework | 8125088 | `174484460045cc0de52a2ad9516edbd7fc1742cc360048d912deeef205c59bfd` |
| Diagnostic app host executable | 55536 | `ae4a0fcaf1f98a9924014a0d59b5046c0a20bdd48ed8c9b5a78aea45a6a05d3d` |

Rebuild the diagnostic only with a distinct new private output and
`--diagnostic` on prepare.py; run.py uses that exact new bundle and
refuses an existing installation. Do not run again without separate
owner authorization. Together with prior actual private KMP Maven/KLIB target-specific publication and
independent device/simulator link-only proofs (#104/#108), normal app simulator SDK execution is now
actually proven. This does not validate device framework/runtime,
physical iPhone/iPad, permissions, recording, public XCFramework
publication or broad platform support.
