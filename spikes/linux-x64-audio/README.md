# Linux x64/ARM64 PulseAudio optional audio development candidates

**No physical microphone, permission, daemon, enumeration or actual capture
test.** This is a separate optional JVM audio leaves on Linux x64/ARM64, not a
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
No normal system-installed host, ALSA, physical/Linux privacy
acceptance, release or model publication; #21/#26/#31 remain open.


## Native ARM64 runner

[53117623191](https://github.com/ic-timon/tinyasr-kmp/actions/runs/53117623191)
at exact `e0c9d72e9aa9c5e9cb3ec9561b4719b196c18624`: SUCCESS, 1m50s,
standard native ubuntu-24.04-arm image ubuntu24-arm64 20261213.212.1.
Exact native aarch64 host/Rust target (no emulation), same pinned miniaudio
and unchanged platform C driver. Ubuntu ports noble/noble-updates signed
metadata verified against the existing archive keyring; exact 17 ARM64
candidate runtime packages total 2,159,138B, eight actually absent
packages 1,250,670B privately extracted, headers 75,574B SHA
392f09198cfff13ec051d090e0df5c94b94f1cccd187637dcc3a1f316d07db8a.
No apt installation or shipped test runtime. Same dependency trace policy,
libpulse/common/codec from isolated exact ports packages, remaining
system libraries. No RPATH/RUNPATH.

- AArch64 ELF 321,760B SHA
  00ca04fb24e9d9a1cb26fb823f4a6c4b22c188811a78e6a18ca7e3f5b351a2c7,
  exact eight JNI exports, DT_NEEDED ld-linux-aarch64.so.1, libc.so.6,
  libm.so.6, libpulse.so.0. Highest audio GLIBC_2.34, measured core
  GLIBC_2.39 (no older-host claim).
- Separate private audio JAR 414,856B SHA
  4ecaa78c75ec15503e04d6f0d706c8f51b0619574cc14096f1bbbc34cdff579f,
  root `top.aporia.tinyasr:tinyasr-audio:0.0.1-linux-arm64-pulse-development`,
  transitive separate core. Exact platform manifest/library resource
  pair in the same defining JAR, no model or Ubuntu runtime libraries.
- Synthetic ring/owner tests, actual source-free public no-device
  authorization/focus tests, exact JNI ABI1 and stale token PASS.
  The initial opposite-x64 inert header extraction result was ambiguous
  because any IllegalArgumentException might have satisfied its assertion.
  Corrected exact same-root positive/header-specific negative proof below.

The first run 53117472786 successfully compiled the ARM64 library and
checked exports but stopped at the previously x64-specific direct
dependency allowlist. The final run verified exact ARM64 OS
`ld-linux-aarch64.so.1` only, never arbitrary native dependencies.
Existing x64 result above not rerun. Manual standard public-main
workflow now selects exactly x64 or arm64; no recurring branch trigger.
Controlled private runtime resolution is test-only and not a substitute
for an ordinary system-installed host or actual physical device/permission
capture validation. #21/#26/#31 remain open.


Independent review correction: [53118061988](https://github.com/ic-timon/tinyasr-kmp/actions/runs/53118061988)
at `b430c3b07a2e3c5b3072fbb305eaf7823fa8632e`, SUCCESS in 1m25s on
the same standard native ARM64 image. Exact same 321,760B audio ELF
SHA 00ca04fb24e9d9a1cb26fb823f4a6c4b22c188811a78e6a18ca7e3f5b351a2c7,
same eight verified private test packages (1,250,670B), direct dependency
set and ABI. Corrected private audio JAR 414,925B SHA
3fb4c0742597d03d16dc24feb63c029fcfb3f713d4b4d98569e5d381069e05fe
(the internal header rejection diagnostic changed; public typed fault
unchanged). Same inert 64-byte ARM64 header first successfully extracted
and closed/empty in the exact same private root; opposite fixture
changes only e_machine to x64 and recomputes its size/digest manifest.
The actual extraction fails specifically with
`audio ELF architecture/header mismatch` and cleans its directory.
No executable wrong-architecture payload or native load of either inert
header. Real source-free denied/unarmed/focus and ABI1/stale token tests
also passed. No physical/system-installed-host claims.
