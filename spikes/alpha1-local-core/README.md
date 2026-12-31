# alpha.1 local Mac ARM64 core inventory (Related #25/#41/#46)

This is the first **private candidate inventory**, not the official
v0.1.0-alpha.1 version, a root KMP publication, signed artifact or release.

The existing independently verified JVM producer from the v2 model-pack
proof and Native producer from the Apple v2 proof were reused: all 101
tracked core/build/lock/wrapper/project input files in each source
snapshot byte-match current main 2ca4997. This verifies the trusted
local snapshots, not a proof of provenance against an attacker able to
modify builds and source. No arbitrary native re-link or repackage;
the existing narrow local stagers copy the actual JAR and KLIBs.

Actual [inventory receipt](verified-local-receipt.json) includes private
coordinates, exact file names/length/SHA256, pinned upstream source and
core source input identity. The existing checks validate the exact
Mac ARM64 JNI resource/ABI10/attested archive and target-specific Native
KLIB manifests/embedded attested C archive. No models, audio module or
other-platform native payload. Separate project and pinned upstream
source license and NOTICE copies are inventoried; these are not a final
license/redistribution review.

| Actual core artifact | Bytes | SHA256 |
|---|---:|---|
| JVM JAR | 1464600 | ad9102bd890a293683b58799eec867552c634172d8fb6ed5bc4d91f55eb56225 |
| Native main KLIB | 395506 | cb15d31c0b3efe963be13390f32f82870d2b4ac72337b1299d39be63e3d18bfd |
| Native cinterop KLIB | 7429183 | 6cafb2d669e6f2370bbf9922a8913835fa4145a2c6155b6af8452506e58113ff |

These exact bytes match the previously independently consumed core JAR
in [JVM v2](../../model-packs/jvm/README.md) and both KLIBs in
[Apple v2](../../model-packs/apple/README.md). Those ordinary consumers
actually ran English LIVE17 / Mandarin LIVE11 same-mode Auto equality
and optional paragraph/cache checks. Reused that existing actual
evidence, not a new run of a repackaged or changed artifact and not a
whole regression matrix.

Reproduce from the trusted actual prior isolated builds:

    python3 spikes/alpha1-local-core/inventory.py --jvm-source "$JVM_SOURCE" --jvm-build "$JVM_BUILD" --native-source "$NATIVE_SOURCE" --native-build "$NATIVE_BUILD" --output "$NEW_PRIVATE_SCRATCH"
    python3 spikes/alpha1-local-core/inventory.py --check "$NEW_PRIVATE_SCRATCH" spikes/alpha1-local-core/verified-local-receipt.json

Actual generated inventory checked byte-for-byte against the exact recorded receipt,
then all listed files verified; missing or changed inventory rejected;
wrong POM version, missing file, wrong Native target and wrong JVM
runtime ABI scratch mutations rejected. No additional dependency,
runtime test, default cache, artifact upload or device action.

Remaining before release: official version/namespace and full root
metadata, signed staging/distribution and applicable final notices,
actual independent consumer of final official candidate bytes, owner
approval of publication. Current private coordinates remain unchanged.
No tag, release, public registry or models distributed. #25/#41/#46
remain open, as do the omitted platform/audio gates.
