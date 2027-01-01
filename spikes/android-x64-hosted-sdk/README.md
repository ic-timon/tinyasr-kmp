# Hosted x86_64 Android SDK admission — BLOCKED, branch-only

Related #19/#22, original acceptance unchanged. Actual owner-authorized
standard public Ubuntu24.04 x64 runner admission
[53124374771](https://github.com/ic-timon/tinyasr-kmp/actions/runs/53124374771)
at `3c321fd03487b69d5c3e6abf4a7163c5d21f497f` completed failure:
host x86_64 kernel7.0.0-1018-aws, 93,050,310,656 free scratch bytes;
existing `/dev/kvm` read/write open raised PermissionError.
No KVM ioctl, no permission/udev/group/sudo change and no software
emulation fallback. Exact pinned Gradle/SDK and stable metadata checks
were not reached. No approved 1.916GB tooling, NDK, emulator, image,
Rust Android target or model download was attempted, no device or
emulator mutation, no native build/link/APK/inference, no release/
distribution/attestation. The temporary exact branch trigger is
removed. Keep this branch-only preflight as observed blockage; do not
claim standard x86_64 Android runtime. A separate allowed KVM access
or an already accessible scoped x64 host must exist before execution.

One separately scoped same-unprivileged-UID, existing-KVM-group-only
admission retry
[53124533890](https://github.com/ic-timon/tinyasr-kmp/actions/runs/53124533890)
at `182a31ab788c4526f4467ad93198bdb836d5fe25` also completed failure.
Actual host x86_64 kernel7.0.0-1020-azure, free scratch89,608,986,624B,
ordinary KVM open denied. Exact observed KVM node was character device
major10/minor232, root owner0, group993 matches existing kvm GID993,
mode0660. One noninteractive sudo same exact ordinary UID and kvm
effective primary group invocation of a fixed Python probe failed to
return its API12 success receipt. The precise cause within sudo/child
is not asserted; no root execution/admission, no group membership,
mode, udev, ACL or persistent changes. No approved archive/model
download or Gradle/SDK validation, emulator or other device action,
build/runtime. No further retry/fallback. Temporary exact branch
push trigger removed again; branch-only failure evidence.

## Verified temporary KVM admission and actual x86-only build

A third bounded admission run
[53124724024](https://github.com/ic-timon/tinyasr-kmp/actions/runs/53124724024)
at `8ff6d1e511ef242c278599154c6d4bd0b09d5ad9` passed KVM API12
as the actual ordinary UID with a temporary ACL for only that UID on
the exact disposable hosted VM char10:232 node. Original root:kvm
mode0660 minimal ACL, exact inode and device identity saved; the
finally and independent always cleanup verified exact restoration.
No persistent user/group/udev permission changes or root emulator.
It stopped at the already-installed Gradle 9.9.3 instead of pinned
9.8.0, no large acquisition. The maintainer then authorized fetching
the already pinned Gradle9.8.0 distribution into private runner
scratch only (not changing project version/default installation).

Combined run
[53125237548](https://github.com/ic-timon/tinyasr-kmp/actions/runs/53125237548)
at `1d76377bcd7fc40e33a99b60cb1dc72f591175e6` actually passed the
same ordinary-UID KVM admission, exact preinstalled SDK API36 and
build-tools 36.0.0, free scratch89,608,757,248 bytes, official stable
Google package metadata, exact Gradle and Rust target metadata before
any approved large acquisition. The actual approved archives below
were bounded, verified, privately extracted and the owned downloaded
files removed after extraction. The SHA256 values for Google archives
are observed additionally to their exact official SHA1 metadata, not
a claim of independently supplied official SHA256.

| Exact archive | Bytes | Observed SHA256 |
|---|---:|---|
| NDK28.2.13676358 android-ndk-r28c-linux.zip | 722261334 | `dfb20d396df28ca02a8c708314b814a4d961dc9074f9a161932746f815aa552f` |
| Emulator37.3.10 emulator-linux_x64-16970787.zip | 350068887 | `a4405349d8a9c52136ab7861e5331dc40e85574bd91cb8889a298a2ff4c52e26` |
| AOSP API36 default x86_64 r02 | 844217077 | `e1b9d9fb665001ef27b16e57d8762a2d54aec6bff617e17506edb8676667b9da` |
| Gradle9.8.0 bin zip | 151611662 | `bafd5ce9cfaea0fbccfdc8439a1ac42fbd4cd9c89dc9a988228d8a2639a58e6c` |
| Rust1.98.0 x86_64-linux-android std | 29476692 | `e05b98104a4790b02a05b0084a01776ae5318266914d093c05c111fa2675f695` |

Official Google SHA1 respectively
`a7b54a5de87fecd125a17d54f73c446199e72a64`,
`5f7314368fc6c05c937f6991bb4106214dc389e7`,
`829c076e8ff448a336097ae25a355b495ba36e2c`.
Gradle and Rust SHA256 also matched the official checksum metadata.
No new version, global installation, apt, cache, binary/model upload,
paid runner or trust attestation. Actual core source was pinned
`c2e03f26442ab2e4b9e14c3919a85eede2f86d84` tree
`fd91d4cf6bca50ba7b797f160a519c3836077f83`, same reviewed production JNI
C source, Rust1.98.0/Cargo1.98.0 and Linux NDK clang19.0.1.

Actual **x86-only development** archive/JNI/AAR (no attestation or
production dual-ABI rebuilt artifact):

| Artifact | Bytes | Observed SHA256 |
|---|---:|---|
| Native static archive | 28752022 | `34cb545a01d7de3d91b9731ce3a115335c9ee0628f57c146e1a0a1450c98e6a4` |
| x86_64 JNI ELF | 2171592 | `89cd031fa0c3d4fba72bd27cd804b5786cfdd66fd042255cc057c7a48c9b6279` |
| x86-only development core AAR | 1527823 | `269cd51a5da9bb9f4f357f43ac6ad309125abe0554df3f55486c42f8f8c5bc42` |
| ephemeral test-signed minified APK | 40790829 | `6914add97f0f0850b201be50979d16c4fdafee0e3dd4d466b02850998795b81d` |

Actual archive 330 ELF object members / 39 exact C ABI exports,
JNI 12 exact exports, DT_NEEDED libc/libdl/liblog/libm, four
PT_LOAD alignment 16384, x86-only local development AAR,
fresh ordinary selected common/Latin Toolchain bindings and
source-free sole Latin coordinate Gradle build. Only prior authorized
public Latin/VAD/LID exact gzip pins (38,016,698 encoded bytes) and
English PCM120640 frames
`06cc04ae48489b7b21000a2c3bfb6f21d687757791824dd16a5288998aaeed3f`.
Actual minified package-only build passed in 1m21s (explicit
lintVitalRelease exclusion, no lint claim), 14 R8 Kotlin metadata
parse warnings. Actual DEX all 12 exact JNI method declarations,
two exception constructors, obfuscated SDK classes and exact SDK
consumer rules; exact selected assets and original license/fixture
notice sidecars, both pre/post local test signing checks, no
permissions, x86 JNI stored at 16KiB ZIP offset180224. This is
file/ELF alignment, not a measured guest page size.

**Initial runtime did not run**: official emulator archive was present
and verified, but `avdmanager create avd` required SDK-manager package
registration metadata ("emulator package must be installed!").
No emulator process or ADB connection/install/inference followed.
Original KVM ACL restored and independently reverified.
A corrected direct private AVD .ini/config.ini uses the exact
verified image properties and kernel/system/ramdisk/userdata paths,
following the earlier project-owned #126 generated format, without
fabricating package registration/trust metadata. Two static synthetic
configuration tests pass, no device launch in those tests. One
bounded corrected retry of the same authorized ephemeral batch
is separately recorded; no public release or physical device claim.

## Corrected same-batch retry: build passed again, executable runtime blocked

Actual final authorized bounded retry
[53125982073](https://github.com/ic-timon/tinyasr-kmp/actions/runs/53125982073)
at `002935e09f22a6de5900a5665ccf65547fa162ed` in a new disposable
standard runner verified the same official archive size/hash pins and
produced the byte-identical native archive (SHA34cb545a… above) and
x86 JNI ELF (SHA89cd031f… above), same 330 object members and 39/12
exports, four 16KiB segments. Actual ordinary minified selected
Latin/common APK package/static native signature/assets/alignment
checks passed again, new ephemeral test signing key and test APK
40,790,829 bytes SHA256
`60618f897ca3a2b1a79f24a7c10e239d94b541adb2f10dd77bab800ad32c0ccf`.
The earlier avdmanager metadata dependency was removed. Actual
pinned emulator executable invocation `emulator -version` exited
127 before the direct AVD configuration could be created or the
emulator booted. The underlying stdout/stderr from that command
was not retained in the receipt; no specific dynamic dependency
cause is asserted. No ADB connection, APK installation, guest
page-size/architecture or SDK runtime, no minified runtime PASS.
Exact original ACL restoration passed in finally and independently
in the always cleanup. No further repeat of the approved large
archive batch, new dependency acquisition or device attempt.
Temporary branch trigger removed. This is observed actual development
build/package evidence plus an unvalidated runtime harness and
concrete executable blocker, not Android x86 runtime or release
support. #19/#22 remain open; same-device full C/JNI V2 trace and
physical arm64 remain separate.

## Lean emulator-first attempts: verified image layout, guest not booted

[53126755865](https://github.com/ic-timon/tinyasr-kmp/actions/runs/53126755865)
at `1fc793d841721dd5bae41bb1fa12a870042e78c3` verified the approved
official emulator archive first. Its actual `-version` initially
exited 127 with missing libpulse.so.0. Only eight previously reviewed
Ubuntu runtime packages (1,311,036 compressed bytes total) were
privately extracted from verified signed Ubuntu indexes, with exact
pinned digests and child-only library resolution, no OS install.
Actual emulator 37.3.10 version then passed. Only then the pinned
API36 image was acquired. The obsolete required userdata.img check
failed; no guest or ADB daemon launch, no NDK/Gradle/Rust/models.
Exact original KVM ACL restored.

The official image central directory was subsequently inspected with
HTTP 206, exact Content-Range bytes 844151520-844217076/844217077,
65,557 bytes only. Its 20 entries include data/empty_data_disk and
not userdata.img. The official [emulator data initialization source](https://android.googlesource.com/platform/external/qemu/+/emu-master-dev/android-qemu2-glue/main.cpp)
recognizes this marker to create an ext4 data disk. The exact pinned
layout is now required, including marker and kernel/system/vendor/
ramdisk files; the legacy userdata path is not accepted instead.
Four synthetic tests passed without emulator or device use.

[53127179706](https://github.com/ic-timon/tinyasr-kmp/actions/runs/53127179706)
at `302a053a7aa1023ad0e49758368bc7f67d40ebfc` on a new disposable
standard Ubuntu x64 runner passed ordinary UID KVM API12 with the
narrow temporary ACL, the executable version with the same private
verified eight-library closure, exact official emulator/image archive
hashes and actual private AVD configuration creation. The launched
emulator reported "Unable to connect to adb daemon on port: 15049";
the ownership gate reported "owned child exited/changed session".
Both exact owned children stopped and ports were free. No actual
guest boot or identity, no APK install, no SDK recognition, no
NDK/Gradle/Rust/model acquisition in this run. Unlike previous runs,
both finally and always restoration refused an unexpected ACL state
rather than removing other entries; original ACL restoration was
not verified on this ended disposable runner. Do not infer the
cause of the changed ACL or ADB startup failure from these logs.
The temporary branch trigger is removed. No further emulator run
is authorized in this experiment.
