# iOS target link-only candidate

Actual iPhoneOS and iPhoneSimulator ARM64 C archives and independent
Kotlin/Native cinterop link, no target execution. See
[measured evidence](../../docs/evidence/G4-01-ios-native-candidate.md).
Use prepared pinned source, existing isolated Rust/Xcode/Native tools,
external network denied. Explicit Amper tasks:

    ./kotlin do nativeIosArm64 -m tinyasr-kmp
    ./kotlin do nativeIosSimulatorArm64 -m tinyasr-kmp

Alternatively `native-build/apple-mobile.py build --source <prepared>
--target ios-arm64 --output <new-scratch>` (or ios-simulator-arm64).
The exact two candidate input keys were subsequently independently
reproduced and promoted to the separate Apple-mobile attestation table;
strict verify-only now passes for those exact identities.
Direct pinned Kotlin/Native cinterop with
matching target and generated .def then `konanc -target <matching>
-library <interop.klib> LinkOnly.kt -o <scratch/link>` verifies link only.

The original candidate evidence is historical. See [actual public iOS
compile/link](../../docs/evidence/G4-01-ios-public.md) for activated
targets and separately acquired approved fixed leaf dependencies.
Actual simulator/device runtime is another authorized gate. Do not run
either target here.
