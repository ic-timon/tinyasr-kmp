# G4-01 iOS native candidate (compile/link only, not attested)

Mac ARM64 27.2.1 (26B131), Xcode27.2 (27B52), both existing iPhoneOS
and iPhoneSimulator SDK27.2 build24B8118. Rust1.98.0 isolated target
stdlibs already installed (aarch64-apple-ios and aarch64-apple-ios-sim);
Kotlin Native2.5.0 existing prebuilt includes both platform KLIBs.
No target/tool installation, device/simulator query/boot/launch or
runtime recognition. iOS15 is provisional compiler/deployment baseline,
not supported-minimum promise. The separate Apple-mobile lock/build
domain reuses trusted G2 source/Cargo/digest/exclusive-install primitives;
existing G2 build.py, toolchain.lock.json and archive attestations
unchanged byte-for-byte.

Actual network-denied commands: prepare exact pinned source through
`python3 native-build/build.py prepare --source <pinned> --output
<scratch/source>`, then `python3 native-build/apple-mobile.py build
--source <scratch/source> --target ios-arm64 --output <new scratch>`
and `--target ios-simulator-arm64`. Each target independently rebuilt in
two fresh work directories, exact byte equality; no target execution.

| Target | Candidate input key | Archive bytes | SHA256 |
|---|---|---:|---|
| ios-arm64 | d9904577d06face29800a00cb7cc3198f3d76ceeecc8d7d122f1b516d27eac75 | 21749696 | acc43a95d561079020f2c08bcc03384b8f910fbb2f4f7ce90b3149419fc47a6c |
| ios-simulator-arm64 | fa79da67933efcb28cb35da102a797d21c137aac3c17f51f211d6b57b3cc6288 | 21747576 | c59a416ac58aca1417ab37df5e48f6cc19295507fb2630ff4a353aaeb605202c |

Each 393 arm64 Mach-O objects and 39 exact C ABI10 exports. Device:
391 Rust std legacy LC_VERSION_MIN_IPHONEOS iOS10, two own crate
LC_BUILD_VERSION platform2/iOS15. Simulator: 391 platform7/iOS14;
two own platform7/iOS15. C link-only probes force-load target archive
and verify final Mach-O executable platform and iOS15 deployment;
`abi_runtime: null`. Actual wrong same-architecture archive parser
negative rejected both directions. Strict verify-only on unreviewed
key correctly rejected, attestation table intentionally empty. Candidate
own isolated build/rebuild supplies local trust for link-only; independent
review must reproduce before recording attestation. No same-arch target
substitution, no inferred ABI runtime proof.

## iOS public Kotlin build blocker

Actual opt-in target/alias/cinterop experiment ran
`./kotlin --shared-cache-dir=<isolated> build -m tinyasr-kmp -p iosArm64`;
native C target built through Amper task, then SwiftPM transitive resolver
failed before K/N compile because both iOS variants of the already
pinned Kotlin dependencies were absent from approved isolated cache.
No external traffic succeeded under deny-network. Source-level reuse of
Apple Native adapter is planned; default target list must not be
activated before this is unblocked.

Metadata-only read from official Maven Central
`https://repo.maven.apache.org/maven2/org/jetbrains/kotlinx/`,
exact missing target artifacts (no binary downloaded):

| Dependency version | iosarm64 bytes | iossimulatorarm64 bytes |
|---|---:|---:|
| kotlinx-coroutines-core 1.10.2 | 888174 | 888260 |
| kotlinx-coroutines-test 1.10.2 | 78316 | 78398 |
| kotlinx-serialization-json 1.11.0 | 382240 | 382304 |
| kotlinx-serialization-core 1.11.0 | 394835 | 394902 |

All 8 target KLIBs exactly **3,487,429 bytes** in official .module
metadata, plus POM/module/checksum records. Proposed bounded acquisition
only these leaf dependencies and metadata, cap10MB; no version change,
new model/assets, other installs or broader network. Existing public
SDK iOS KLIB, independent sample link, actual simulator and physical iPhone
remain unmeasured; #36 open.

Actual direct pinned Kotlin/Native cinterop compiled both distinct
target archive definitions: `cinterop -def <target/tinyasr.def>
-target ios_arm64 -o <scratch/interop>`, similarly
`ios_simulator_arm64`, existing isolated Konan data/JDK25, network
denied. KLIB SHA256 device
`66c09fb10756c5b1a72e51e254566525ffb26bd6c005df86f03faf2492e949c9`,
simulator `3d817756c428c7cb5c73f4734aa6ef208dcfd7378007f43799d0795be955a569`.
Separate model-free Kotlin file calling tinyasr_version compiled and linked
with `konanc -target <matching-target> -library <interop.klib>
LinkOnly.kt -o <scratch/link>`. Final linked Mach-O executable
platform/minimum checked: device2/15.0 SHA
`287bc687aaa538ff4e96ff168e0f1d4422b6df3599523ac2f48ce557ee5d188b`,
simulator7/15.0 SHA
`5011d9ff052c8c8036d637816363954adc83fb7fe7140e4102004d29946fd474`.
Not executed; direct C interop link is not normal public SDK consumer proof.

Default targets/source layout restored unchanged after blocked SDK
compile. Actual network-denied `./kotlin do nativeIosSimulatorArm64
-m tinyasr-kmp` on this default graph passed, produced the exact same
simulator candidate key/digest; no missing leaf resolution or simulator
execution in explicit candidate task. Both iOS native commands remain
opt-in only; no default cinterop activation until full compile is proven.
