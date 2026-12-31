# G2-07 public Native consumer (partial #22)

Implementation `633b52a1f109ed5bf23f29e5cc79eee73fd28a34`. macOS ARM64
27.2.1 (26B131), Xcode 27.2 (27B52), Rust 1.98.0, Kotlin Toolchain 0.15.0 /
Kotlin 2.5.0, existing Temurin 21.0.12+8 (build plugin) and provisioned
25.0.5.1+2 (Native compiler). The platform actual validates readable
absolute local regular files, then opens the existing NativeTransport;
the approved common task facade, transport/PCM/lifecycle and public
signatures are unchanged.

- Actual network-denied `native-build/build.py prepare --source <pinned>`
  and `./kotlin --shared-cache-dir=<isolated> build -m tinyasr-kmp -p macosArm64 --build-dir=<scratch>`
  compiled main and tests and linked the test executable. Clean source
  snapshot, only two prior verified JDK provision-state files reused:
  `jdk-list-download-9a11f15790` and
  `jdk-provisioning___majorVersion__25_-a1d432fb5a`. Initial isolated
  build attempted JDK-list refresh under network denial and was stopped;
  supplying JDK25 globally failed JDK21 plugin selection. Reused existing
  isolated JDK provision-state and known compiler cache instead, no new
  download or toolchain change. Debug KLIB only.
- Attested static archive key
  `4983302686c9ab909dc575eb02e161470801a9e4c30cb56c2f4c942f1c925999`,
  SHA256 `bcff676bb9076582524c7a6eb0f85a7a6e47784d16552b9b89e4784fc8bb3e5f`,
  22,095,880 bytes, ABI10, 393 members, 39 exports. The embedded cinterop
  archive was independently checked against the exact attestation.
- Scratch-only direct Native leaf locator contains the actual main KLIB,
  206,068 bytes SHA256 `6f13bd7d0ac1d7162fb6a06993a53b65538446be75dd6d4e10ae317dfb115ccf`,
  and actual cinterop KLIB, 7,429,179 bytes SHA256
  `03252ab28f78ecf6a3a92179d9ea9561aae48f5efab6f8b96021bed711d1cd77`.
  Explicit local module/POM metadata links both KLIBs with normal runtime
  dependencies. No root KMP publication or release. Stage negatives:
  same-size one-byte mutated embedded archive, swapped KLIB roles, and
  pre-existing repository each rejected; no output for failed new stages.
- Moved original scratch producer and build paths away **before**
  independent Amper consumer compile/link/run, network denied. Actual
  compiler args used the staged two KLIBs, no friend flag, no producer
  source, Cargo, Rust/NDK variables. Executable Mach-O arm64 SHA256
  `34ace6ed7ff0b9cc56f102c1922155fc884f06d4e92ae2cfc84054d7f8e7ed1d`;
  `otool -L` lists only macOS system frameworks/libraries (no JNI or
  producer library). Nonfatal existing Kotlin Native system cache linker
  warnings observed. Actual result:
  `PASS public Native artifact FILE/LIVE/chunks/cancel/reuse/close/self-close/external-close`.
  Same pinned English fixture and decoded model hashes as
  [JVM evidence](G2-07-public-jvm.md), FILE/LIVE each 17 units, monotonic
  revisions, exact FILE chunk parity, single-use rejection, cancelled
  non-EOF input never completed, owner reuse, self-close typed Protocol
  including terminal callbacks, external close cancelled suspended
  collector; unrelated sibling survived. Relative/directory/missing
  paths each report ModelUnavailable. No new corpus or asset.
- Actual linked Native regression executable invoked under denied network:
  **65/65** tests. Re-ran previous corrected independent Gradle JVM consumer
  offline (exact common/JVM sources byte-identical) PASS; verified its
  earlier JAR SHA unchanged from [JVM evidence](G2-07-public-jvm.md).

Commands and sample: [Native sample](../../spikes/g2-07-public-native/README.md).
All changes are limited to this local public Native increment. Android/Wasm
public runtime, root publication metadata, arbitrary custom AudioInput
ownership and G3 model/provider/Auto/LID/cache policy remain outstanding;
no device, microphone, new download, quality threshold, or release claim.
