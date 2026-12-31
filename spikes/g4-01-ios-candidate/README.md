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
Candidate key is not an attestation; verify-only fails until independently
reviewed archive digest. Direct pinned Kotlin/Native cinterop with
matching target and generated .def then `konanc -target <matching>
-library <interop.klib> LinkOnly.kt -o <scratch/link>` verifies link only.

The default SDK target list and existing Mac/Android publication graph
are unchanged. Full iOS SDK target activation requires the existing
pinned version Maven leaf artifacts listed in the evidence, a real
KMP compile and independent public link; actual simulator/device runtime
is a separate future authorized step. Do not run either target here.
