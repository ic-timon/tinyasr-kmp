# Linux x64 PulseAudio optional audio development candidate

**No physical microphone, permission, daemon, enumeration or actual capture
test.** This is a separate optional JVM audio leaf on Linux x64, not a
released host support promise. The same public PCM/audio scope API and
reviewed desktop foreground owner, ring, bounded callback, stop/drain,
cancel/release protocol are reused; historical private Mac-named bridge
symbols are intentional internal implementation reuse.

```kotlin
val access = LinuxMicrophoneAccess()
val host = createLinuxMicrophoneHost(access)
// App owns foreground and permission observations; no SDK permission query.
// On explicit user action, supply cached authorization and arm;
// if a permission dialog was necessary, permission result only prepares
// Ready, and a fresh explicit Start is required.
access.foreground(true)
check(access.beginPermissionCheck())
check(access.permissionResult(PermissionObservation.Granted)) // only real cached grant
check(access.explicitStart()) // explicit user action only
host.withMicrophone { mic ->
    asr.recognize(mic).collect { update -> /* render */ }
}
```

Actual backend admission is explicit PulseAudio only through the normal
owned `/run/user/<euid>/pulse/native` local Unix socket. No daemon autospawn,
PULSE_SERVER network discovery, ALSA/null fallback, playback or microphone
query on construction/inspection. It resolves the actual server default
source only after host admission, refuses monitor/mute, supplies an explicit
source ID to miniaudio's pinned DONT_MOVE behavior, and checks default
source/mute again during capture. Any source/route/revoke/focus/device
fault aborts instead of automatic restart. Only 16/44.1/48 kHz and supported
channel counts/periods are accepted, with existing conversion/ring path.
PulseAudio/PipeWire compatibility, physical/virtual source semantics,
server responsiveness, real callback timing and permission behavior are
unmeasured. Known upstream/OS calls may block; no hard interruption,
allocation-free upstream or zero-gap/silence guarantee is made.

## Actual development proof

[53116624617](https://github.com/ic-timon/tinyasr-kmp/actions/runs/53116624617)
at exact `d8b00c4a7ff18812c899532bb9681160141a5098`: SUCCESS, 2m11s,
native standard ubuntu-24.04 x64 image ubuntu24 20261129.29.1,
Temurin JDK21/pinned Kotlin Toolchain2.5/Rust1.98.0.

- Official Ubuntu archive signing key verified the live noble and
  noble-updates InRelease records; exact signed package-index hashes and
  bounded concatenated XZ streams checked. The fixed candidate runtime
  closure is at most 2,225,502 bytes; eight actually absent packages
  extracted privately, 1,311,036 B: libpulse0, libasyncns0, libsndfile1,
  libflac12t64, libmp3lame0, libmpg123-0t64, libopus0 and libvorbisenc2.
  Matching libpulse-dev headers 75,576 B SHA
  8a42a80e8ff4d99995998df809809a8d7f51a1d432abe15f739f4f64b950e57b.
  No apt installation/global configuration or runtime package shipped.
- Exact existing miniaudio 0.11.26 MIT-0 source pin, official source
  hash/size and Git blob verification. Existing synthetic C ring callback,
  final-packet admission barrier, fault/downmix/close and actual foreground
  token owner with fake driver tests passed. No device code called.
- Actual x64 audio ELF 298,936 B SHA
  be7fab1d882cd2dd1312334b5fbf92f6bb53f797bbb380f9850981e30cd217f1
  (same as previous compile). Exact 8 JNI exports, direct NEEDED libc,
  libm and libpulse.so.0, no RPATH/RUNPATH. Highest audio ELF GLIBC_2.34;
  core ELF remains GLIBC_2.39 on measured host. No older-host claim.
- Audio JAR 413,873 B SHA
  c9f884e206fd2dd66ea1a56f19d96b1b52fd85b8c2f149f0e37930af10d35b9d.
  Private root coordinate
  `top.aporia.tinyasr:tinyasr-audio:0.0.1-linux-pulse-development`,
  transitive separate core; exact verified runtime/manifest pair and
  license notices, no test Ubuntu libraries, model or audio data bundled.
- Own ELF dependency trace under *explicit runner-private child-only*
  library resolution checked libpulse/common and codec dependencies from
  private exact extracted directories, remaining system libraries. Existing
  child LD_* overrides removed, no environment/global policy mutation;
  no scratch search path or fallback embedded in artifact. This is a
  controlled no-device runtime proof, **not equivalent to the ordinary
  system-installed PulseAudio host/security acceptance**.
- Independent source-free public consumer (only optional audio coordinate)
  passed denied/unarmed/focus-lost gates; separate inert reflection probe
  actual same-codeSource packaged JNI ABI1 and stale token PASS. Neither
  invokes prepare/start/actual OS capture. Local JDK21 offline
  core/audio source compilation also passed.

Earlier 53115486564 / 53115875875 failed preinstalled header/runtime
prerequisites; 53116190359 stopped signed index decoder at concatenated
stream, 53116326723 passed actual native/package but stopped on inherited
runner child loader override. Final run above fixes these bounded setup
issues. Temporary branch trigger removed; manual public main only.
No normal system-installed host, ARM64 audio, ALSA, physical/Linux privacy
acceptance, release or model publication; #21/#26/#31 remain open.
