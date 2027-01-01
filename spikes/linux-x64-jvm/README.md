# Linux x64 JVM: actual hosted development candidate

Related #37/#20/#22. The existing single-platform JVM loader accepts a
verified Linux ELF resource from its own JAR; this isolated producer
builds the real pinned Rust C API and JNI bridge on Linux, not a Mac
cross-compile. The actual one-target KMP projection preserves common
and JVM source bytes, registers the real resource pair, and uses
Kotlin Toolchain 0.15.0 local publication in ephemeral scratch.
The independent ordinary consumer depends only on the private root
coordinate `org.tinyasr.linuxcheck:tinyasr-kmp:0.0.1-development`.
Not a release coordinate, no friend path or producer sources.

The standard public-repository-only workflow uses Ubuntu 24.04 x64,
pinned actions, Python3.14.7, Temurin21.0.12+8, Rust1.98.0 from official
existing pins, and the Kotlin2.5.0 wrapper/dependency pins. No paid
runner, secret, persistent Actions cache, artifact upload or publication
to a remote registry. The merged lane is explicit manual public-main
only; the temporary branch trigger used for the evidence is removed.

Actual run:
[53063759337](https://github.com/ic-timon/tinyasr-kmp/actions/runs/53063759337)
at `7fa5ad64f5fd071ded14ead3db2e4b02b60ddddf`, SUCCESS, 1m21s.
The earlier [53063579166](https://github.com/ic-timon/tinyasr-kmp/actions/runs/53063579166)
built native successfully but failed Kotlin compilation because the first
projection used jvm/lib rather than common/JVM KMP fragments. The
corrected run preserved expect/actual and succeeded end-to-end.

- Hosted image ubuntu24 20261129.29.1, x86_64, GCC 13.3.0, glibc 2.39.
- Exact locked upstream commit c2e03f26442ab2e4b9e14c3919a85eede2f86d84,
  tree fd91d4cf6bca50ba7b797f160a519c3836077f83, all declared source
  bytes and generated Cargo.lock verified, Cargo offline with no external
  packages. Rust static archive and JNI shared object were byte-identical
  on both hosted runs (observed, not a registered trust record):
  - archive SHA256 227c68c9c705612300ec9d22222f7589883baac9f87e5342670bd699205ddde0
  - JNI SHA256 503b7c3fb66231f2a675b23648f8a6854802688371f229bfd2c5cf82043f346a
  - actual 39 C API exports, 12 exact renamed JNI exports; ELF64 x86-64
    shared object, no RPATH/RUNPATH. NEEDED: ld-linux-x86-64.so.2,
    libc.so.6, libgcc_s.so.1, libm.so.6. Highest required versioned
    glibc symbol GLIBC_2.39; **not** a claim of older distro support.
- Actual private JVM JAR 2,782,590 bytes SHA256
  82cfe0fe7e1eda94bfd211054b5bfbede00bcfe3952e406a3c48c5c50a1a73cf;
  exact manifest/library resource bytes verified.
- Existing locked English + VAD public encoded/decoded model hashes:
  - English: 7f2dcfcf16abd076769291aff538afa48ae08697c1ec69b90c7b9896f28b2e20
    / 93d31b5893148bc52012611ad0075fd84d1b51eee5b32bac8fca39fa1c8afdf3
  - VAD: 4f4fd094f7d05a852d037c5c190c91fd2c0b87047f4f788da63ad7322e7fbc13
    / f6f4407b41e05e277e7f5cfd9b9ae957b1dfe763c6076a934734c0b448e09b31
  - Fixture preparer verified committed licensed PCM pins; only English
    recognition executed, no transcript reported. English f32le PCM
    120,640 frames / 482,560 bytes, SHA256
    06cc04ae48489b7b21000a2c3bfb6f21d687757791824dd16a5288998aaeed3f.
- Actual ordinary packaged JNI loader, ABI10, FILE and LIVE both speech
  with nonempty timed units, scoped close, reject task after close:
  `PASS Linux x64 ordinary ABI10 FILE LIVE CLOSE`.

Reproduction: after pinned workflow setup, run
`python3 spikes/linux-x64-jvm/run.py "$RUNNER_TEMP/tinyasr-linux-x64"`
with an absent destination, explicit isolated cache, and pinned Rust/JDK.
This is an unsigned observed provenance receipt: no trusted archive
attestation was added, no remote registry or signing operation occurred.
Release-grade provenance, glibc compatibility beyond this image,
wrong-architecture actual rejection and real ARM64 execution remain
open. No Linux Native, physical audio, or other platform claims.
