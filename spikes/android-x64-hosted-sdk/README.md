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
