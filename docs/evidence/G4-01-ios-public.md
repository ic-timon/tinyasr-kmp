> Subsequent actual isolated simulator standalone SDK execution: [probe](../../spikes/g4-01-ios-simulator/README.md). UIKit application receipt remains unverified.

# G4-01 iOS public SDK compile/link (partial #36)

Actual core iOS ARM64 device and ARM64 simulator targets are now
registered in the Kotlin Toolchain module and share the unchanged
previous Apple Native transport, ModelStore filesystem/RawInflater,
task facade, LID/Auto and context implementation. Each target uses its
own generated C interop and target-specific reviewed static archive.
No optional audio iOS target or new microphone/permission path.
No actual simulator or device run; #36 remains open.

## Fixed official dependency acquisition and trust

Mac ARM64 27.2.1 (26B131), Xcode27.2 (27B52), installed iPhoneOS and
iPhoneSimulator SDK27.2 build24B8118, existing Rust1.98.0 iOS targets and
Kotlin Native2.5.0. Timon approved exact routine fixed version dependency
acquisition in private project cache on Dec31 18:04 UTC+8; no new model,
toolchain, install or user-cache modification. The prior [candidate](G4-01-ios-native-candidate.md)
8 leaf KLIBs (3,487,429 bytes) plus official POM/module and SHA512 checksum
records were downloaded only from Maven Central
`https://repo.maven.apache.org/maven2/org/jetbrains/kotlinx/`,
verified exact SHA/size, and installed exclusively in an APFS clone of
the already isolated Kotlin dependency cache. A first conservative
metadata-component check rejected the root-module redirect shape before
install (reserved <2MB within cap). Successful verified eight-leaf
transfer **3,540,151 bytes**. The denied-network actual resolver then
identified only pinned transitive atomicfu0.26.1 target leaves. Under
the same routine approval their exact official main/cinterop variants
were verified before fetch (51,156+3,745 / 51,240+3,821 bytes,
device/sim), plus official module/POM checksums (vendor SHA1;
KLIB SHA256/SHA512 from verified module). Additional **121,794 bytes**.
Total successful verified bytes **3,661,945**, even including the
rejected initial attempt below the approved 10MB batch cap.
[Exact official file identities](G4-ios-maven-receipt.json); no other
network acquisition or version upgrade. All remaining builds denied
external network, with explicit cloned Kotlin/Native caches.

Apple mobile trust records contain precisely the independently
reproduced existing #97 candidate keys (review #97 comment 8249630685);
G2 builder, original host lock and attestations unchanged. Actual strict
verify-only of both original artifacts passed exact C model-free
link/version-export checks, no target execution.

| target | archive input key | bytes | SHA256 |
|---|---|---:|---|
| device | d9904577d06face29800a00cb7cc3198f3d76ceeecc8d7d122f1b516d27eac75 | 21749696 | acc43a95d561079020f2c08bcc03384b8f910fbb2f4f7ce90b3149419fc47a6c |
| simulator | fa79da67933efcb28cb35da102a797d21c137aac3c17f51f211d6b57b3cc6288 | 21747576 | c59a416ac58aca1417ab37df5e48f6cc19295507fb2630ff4a353aaeb605202c |

## Actual producer and isolated local artifact graph

Using the pinned prepared source (existing authorised source clone),
the cloned caches and explicit existing SDK/Rust:

```sh
python3 native-build/build.py prepare --source <pinned>
./kotlin --shared-cache-dir=<clone> build -m tinyasr-kmp \
  -p iosArm64 -p iosSimulatorArm64 --build-dir=<scratch/build>
```

Actual both public core main KLIBs, test KLIBs, and test executable
**compile/link PASS**. Tests not run. Fresh archive output matches
the corresponding reviewed identity, 393 Mach-O members, 39 C
exports; deployment iOS15 compiler baseline, not supported-minimum
promise. K/N emitted pre-existing debug static-cache symbol warnings.

Fresh scratch-only publish config (enable publishing only in copy,
group `org.tinyasr.g4check`, version `0.0.1-g4-ios`, only repository
mavenLocal, explicit scratch Maven root, network denied):
`./kotlin publish mavenLocal -m tinyasr-kmp --build-dir=<fresh-publish-build>`.
All six target compiles, two Apple interop commonization groups, and
actual local publication PASS. Reusing a pre-publication build directory
first failed due stale unqualified cinterop name; fresh build directory
regenerated exact group-qualified interops. No change to vendor cache
or broad workaround.

Updated existing narrow Android stage graph independently specifies both
new iOS target leaf/redirect/file sets and exact POM dependencies.
Actual root metadataApiElements now references exact
serialization-json1.11.0/coroutines-core1.10.2/stdlib2.5.0 (Apple
commonized metadata); JVM/Android/Wasm API dependency remains only
exported coroutines. No wildcard/opaque checksums accepted.

```sh
python3 native-build/android-package.py stage \
  --build-dir <fresh-publish-build> --repo <raw-local-repo> \
  --output <new-local-stage> --group org.tinyasr.g4check --version 0.0.1-g4-ios
```

Actual strict stage PASS seven coordinates/156 files,
SHA256SUMS `a8a625744e42b0344a8557036f6b2b5183dda85a07ccc9f1f7748e14288b1cd2`.
Existing Android native AAR relocation verified both archives/link bytes.
Android package graph/semantic tests 10/10 (including new exact iOS
leaf/redirect/interops). Independent ordinary Android root-coordinate
AGP debug consumer recompiled with this staged repo, 36/36 tasks,
both exact ABI JNI bytes/16KiB and zipalign PASS, no permissions;
APK 5866811 bytes SHA
`526834bfc14005262ea36fd35f22cfaed324ec684beb40f4ad5cddc8b8d8a1bb`.
D8 301 rewrite warnings observed; no Android runtime/minification proof.

## Actual independent ordinary public consumers

See [sample and commands](../../spikes/g4-01-ios-public/README.md).
A new Amper consumer with no core source, no friend or native toolchain
dependency, sole root staged SDK coordinate, ordinary public usage
source compiled both iOS targets PASS (no app execution).

Separate standard Kotlin/Native compiler link-only consumer copied
the exact staged leaf KLIB pairs and verified official dependency
KLIB identities; verified each embedded C archive against reviewed
target identity. Both original producer native archive/header paths
were moved aside (only our scratch output retained) **before** link.
No producer sources/friend flags, no Rust/Cargo or device. Each public
sample links actual ModelStore/offline local install, detection, Auto,
streaming, chunked/file task and context calls.

| Target | public main KLIB SHA256 / bytes | cinterop SHA256 / bytes | independent executable SHA256 / bytes |
|---|---|---|---|
| iOS device | 33a78d4ef772ea605a8fd1835312ff8c9aae981b6ec6420ed5aaef40a71eb3b9 / 348152 | 069f1e89c8f259d568b5e49044c6ceef83c6d15fb6c5589e89ebcd48d0a58700 / 7307878 | 7b3a68556f78725d95ac2f017281f177cdd2b667b9c5bb1e2669d31e19435a92 / 6887768 |
| iOS simulator | 51ffe4c2d0c63c7583ffe02c18442586488195ad0d18f66ad50036ae996d2378 / 348224 | b52821362268aba2febf72d3dafb4e37356d2a5c03d478d522b8006d265c622b / 7310186 | e6659eeeffab64c9bf0799bc137b8500ed75aadf8ff5d63075a69d9b1c854c04 / 6892120 |

Both actual ARM64 Mach-O executables link with iOS deployment15.0,
LC_BUILD_VERSION platform IOS(2) versus IOSSIMULATOR(7), K/N linked SDK
field27.0. Neither executable was run. This is actual public compile/link
(P2), **not** iOS P4 real inference/P5 runtime, device install, signed app
acceptance or permission proof. Actual simulator/physical separately
authorized gate remains open; no remote publication, release, support
promise, model acquisition or API freeze.
