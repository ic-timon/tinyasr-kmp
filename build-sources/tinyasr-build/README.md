# Local build plugin boundary

This is the production project's **minimal executable plugin skeleton**.
It is not the native build or publishing pipeline. Run from repository root:

    ./kotlin do checkBootstrap -m tinyasr-kmp

The task reads the local toolchain lock and writes a bounded marker beneath
the Toolchain-managed task output directory. No network or native build is
triggered by this task. The plugin itself uses the pinned JDK major version.

Future integration must follow [ADR-0001](../../docs/adr/0001-amper-packaging-adapters.md):
- G2: Cargo/Clang/NDK target tasks and generated target-specific cinterop
  definitions; keep inputs/outputs explicit and architecture-specific.
- Android: after unsigned Toolchain AAR production and before final Maven
  metadata/signatures/checksums, invoke a narrow deterministic adapter
  to relocate declared JNI payloads. Validate final AAR and consumer APK.
- G5: publish explicit same-version Web asset artifact before signing;
  consumer resolves and verifies its separate worker/Wasm files.
- G6: single authoritative producer roles and atomic verified assembly.

The tested fixture adapter at spikes/g0-03/package_adapters.py deliberately
pins fixture group, paths, version and stub names. Do not point it at real
SDK artifacts or copy the fixture unchanged into this module. Adapt its
verified contracts when real G2/G5/G6 artifacts exist. Native build commands
and production publication are intentionally not wired here.
