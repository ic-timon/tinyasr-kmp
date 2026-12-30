# Local build plugin boundary

This production project's pinned Toolchain 0.15.0 plugin exposes the
bootstrap check and G2-01 native static build tasks. See the
[native build setup](../../native-build/README.md), including explicit
source preparation and installed-tool prerequisites.

    ./kotlin do checkBootstrap -m tinyasr-kmp
    ./kotlin do nativeMacArm64 -m tinyasr-kmp
    ./kotlin do nativeAndroidArm64 -m tinyasr-kmp
    ./kotlin do nativeAndroidX64 -m tinyasr-kmp

The native actions use separate declarative inputs and target-specific
outputs; automatic Amper execution avoidance is disabled only for these
actions, because the backend independently verifies pinned installation
and actual cache bytes every time against the reviewed archive attestations
(or an independently rebuilt exact archive for unknown input keys). `registerMacCinterop` references the
Mac static output as an input and supplies the exact generated `.def`
file registered for `@macosArm64`. Do not package intermediate `.a` files
as resources. Future JNI linker tasks consume the corresponding
`nativeMacArm64`, `nativeAndroidArm64` or `nativeAndroidX64` action
output and register actual shared library payload paths.

Remaining integration must follow [ADR-0001](../../docs/adr/0001-amper-packaging-adapters.md):
- G2: JNI/native wrapper, runtime shared-library links and resources;
  Android unsigned AAR narrow relocation only after actual JNI linkage.
- G5: explicit same-version Web asset artifact before signing.
- G6: single authoritative producer roles and atomic verified assembly.

The tested fixture adapter at `spikes/g0-03/package_adapters.py` deliberately
pins fixture group, paths, version and stub names. Do not point it at real
SDK artifacts or copy the fixture unchanged. No release/publishing task
is wired here.
