# ADR-0001: Keep Amper primary; isolate Android and Web packaging adapters

- Status: Accepted architecture decision (Timon, 2026-12-30); implementation spike subject to independent review, not release approval.
- Related issues: #3, #5 (main skeleton after G0).
- Context: [G0-03 original evidence](../evidence/G0-03.md). Kotlin Toolchain 0.15.0 Android
  output placed Rust/Clang .so in a nested JVM JAR, not root JNI entries.
  Wasm resource hooks yielded an empty KLIB resource directory. Staged
  post-processing and explicit sidecar were viable candidates; 7 of 29
  artifacts differed bytewise in two clean macOS publications.
- Options: replace the build with Gradle; maintain two library builds; keep
  one Kotlin Toolchain producer with a narrow pre-publication packaging layer.
- Decision: third option. Amper/Kotlin Toolchain 0.15.0 remains the sole
  library build candidate; approved consumer Gradle project is a test fixture
  only. Do not freeze production toolchain until the actual gate is resolved.

## Android

1. Amper builds C/Rust Android binaries and target AAR. Use pinned target and
   declared native input hashes, expected ABI set, library paths and exact AAR
   entry schema. Stage *only* the designated Android coordinate.
2. Relocate declared native files from nested code JAR to jni/<abi>; preserve
   code and manifest payload, reject signed/encrypted/duplicate/unexpected
   input and wrong ELF machine or PT_LOAD alignment.
3. Rewrite affected Gradle Module Metadata file size/digests; verify AAR POM
   packaging and coordinates, root redirects and unaffected payload. Generate
   final checksums only after all transforms. No transformation after signing
   or publishing; never overwrite a release.
4. Independent AGP consumer must resolve the root coordinate, produce APK
   with both libraries and pass 16 KiB alignment. Device smoke is separate:
   run real JNI on available 16 KiB arm64 emulator and record exact outcome.
   No implication of ASR or x86_64 device compatibility.

G2-05 implements the narrow unsigned Android adapter in
[native-build/android-package.py](../../native-build/android-package.py).
The regular generated raw AAR remains an intermediate; the designated
standalone AAR or atomic final Maven stage is the artifact to consume.
The stage checks the exact POM semantic contract as well as GMM, including
the direct Gradle metadata marker comment and unqualified fallback
dependencies at every coordinate, using unprefixed producer element
QNames in the default Maven namespace: the pinned Gradle reader does
not accept even equivalent prefixed root or child element names.
Without the root marker Gradle may
successfully build an APK with the JVM instead of Android artifact.
The actual debug AGP consumer has both ABIs and 16 KiB-aligned stored
APK entries. Kotlin2.5 metadata rewrite warnings in the observed
AGP9.2.1/R8 toolchain remain a public/minified compatibility gate, and
#19 still owns real device validation.

## Web

Amper produces independent same-version Web assets coordinate. Consumer
explicitly resolves/fetches that exact version, extracts only declared assets,
verifies metadata, SHA-256 and asset paths, and serves the files beneath a
documented same-origin static base. Worker resolves its Wasm URL relative to
its own script. Do not depend on implicit KLIB resource injection or claim it
is fixed. A browser loads the published assets and executes the Worker; a
future SDK integration must expose a documented base URL and reject version
mismatches. Test bundler/hosting integration in G1/G4 as applicable.

## Cross-host release ownership

Use one authoritative runner per coordinate or slice, isolated staging,
explicit expected coordinate/version/file digest manifest and single assembly
job. Root/common/JVM metadata are produced once, not overwritten by leaves.
Each platform owns its target coordinates and native runtime slices; desktop
native runtime must be assembled into one coordinate with distinct OS/arch
paths and one authoritative metadata writer. Never merge same-coordinate
outputs by identical name or apparent identical bytes. Reject duplicate owner
even if bytes match. Generate root/leaf redirects coherently and verify
complete final Maven artifacts before independent consumption/signing.

The G0 fixture stages **full local** publications from two actual builds into
disjoint authoritative roles, then tests assembly and duplicate/version
rejection on macOS. It does not yet implement partial-host production builds,
Windows/Linux real native runtimes, cross-host metadata root assembly, CI or
a signature/upload pipeline.

## Exit and rejection criteria

If upstream Toolchain fixes native/worker packaging, remove each adapter only
after equivalent real independent consumption and reproducible artifact tests.
If metadata semantics or signing cannot be preserved, if correct APKs or
browser assets cannot be consumed, or if cross-host ownership cannot be
validated, keep the gate open and reassess (do not add a second library build
without approval). Later G4/G6 host/release gate assignments require owner
decision. Independent reviewer verifies evidence; no SDK release approved.
