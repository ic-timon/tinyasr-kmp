# Linux x64 / ARM64 JVM: actual hosted development candidates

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
wrong-architecture and ARM64 evidence are recorded below. No Linux Native, physical audio, or other platform claims.


## Actual ARM64 and wrong architecture check

The same limited producer/consumer is parameterized by explicit x64 or
arm64, requiring corresponding native machine, Rust host, JVM arch,
ELF shared object and system-loader dependency. The temporary ARM64
branch trigger was removed after the run; manual public-main workflow
dispatch selects exactly one standard runner, `ubuntu-24.04` (x64)
or `ubuntu-24.04-arm` (ARM64). No follow-up task was automatically
dispatched.

[53064455244](https://github.com/ic-timon/tinyasr-kmp/actions/runs/53064455244)
at `7ce95d92b32f1e87e6ed9d57e12dd1c5cc0c1544`: SUCCESS, 1m09s.
Native hosted image ubuntu24-arm64 20261213.212.1, actual aarch64 host
and Rust target aarch64-unknown-linux-gnu, GCC13.3.0
(13.3.0-6ubuntu2~24.04.2), glibc2.39. Same pinned upstream, Kotlin,
Rust, English/VAD encoded+decoded model SHA and English PCM as x64.

- Actual archive SHA256 e61192e48bcbe3d74867f2be048eb0d6ec549e4b01028e53c323f1fe94be6d20
- Actual JNI SHA256 ce87c837c93dcca29d11741d2028bd118a12e33c8386148ba2c15eb809f27714
- Actual private JAR 2,645,782 bytes SHA256 e3aace316cabecfb99d4f01753fb10d20065934ce0c837dd5f1e078e789c932e
- Actual 39 C API exports, 12 JNI exports; NEEDED ld-linux-aarch64.so.1,
  libc.so.6, libgcc_s.so.1, libm.so.6; no RPATH/RUNPATH; highest required
  glibc symbol GLIBC_2.39 (only this host measured).
- `PASS Linux arm64 ordinary ABI10 FILE LIVE CLOSE`.
- `PASS Linux wrong architecture rejected before load`.

The latter used a separate copied private Maven repository and a new
consumer build/home, exact JAR classes retained but the runtime resource
replaced with a 64-byte **inert ELF header only**, opposite x64 machine,
and valid resource length/digest plus updated leaf metadata checksums.
No executable wrong-architecture payload exists. The SDK's actual
header validation throws a specific internal mismatch, converted by
the real public API into `AsrException.Unsupported` with explicit
`packaged JNI runtime architecture/header mismatch`; no native code
loads. The ordinary consumer requires this precise typed outcome.
The earlier real x64 positive evidence is unchanged. Both arch fixture
runs and ARM64's actual wrong-arch rejection satisfy the narrow
#37 development gate subject to independent acceptance; the generalized
x64 negative lane has not yet been rerun. No formal release, signed
provenance/attestation promotion, Linux Native, older glibc host claim,
device/microphone or wider support promise.

Explicit architecture reproduction after pinned workflow setup:
`python3 spikes/linux-x64-jvm/run.py "$RUNNER_TEMP/tinyasr-linux-arm64" arm64`.
