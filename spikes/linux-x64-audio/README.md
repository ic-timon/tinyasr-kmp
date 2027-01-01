# Linux x64 PulseAudio optional audio candidate (blocked)

Branch-only implementation, not a supported or published runtime. Reuses
the reviewed desktop foreground owner, ring and host admission protocol;
explicit PulseAudio only, no auto fallback/autospawn, fixed local user
socket, selected default capture source (not playback monitor). No
permission/device query at factory/inspection, no automatic recording.

- [53115486564](https://github.com/ic-timon/tinyasr-kmp/actions/runs/53115486564)
  exact 1f0fb42adbae1888b563f6a07c57ab61246d298a on standard ubuntu-24.04
  was blocked by missing preinstalled libpulse development metadata.
- [53115875875](https://github.com/ic-timon/tinyasr-kmp/actions/runs/53115875875)
  exact 7aed50f611d10ee8cddbd4283492d3f8f3b0a718 additionally verified
  that the actual runner has no installed libpulse0:amd64 package.
  Stopped before acquiring any headers, miniaudio source, Rust or native
  audio artifact. No apt installation or runtime download.
- Current JVM core/audio source projection compiled locally with existing
  isolated pinned JDK21/Kotlin cache and network denied. No Linux C
  compile/link, JNI ABI, packaged consumer or physical capture evidence.
- Official noble-updates archive metadata identifies libpulse-dev amd64
  1:16.1+dfsg1-2ubuntu10.1, size 75,576 bytes, SHA256
  8a42a80e8ff4d99995998df809809a8d7f51a1d432abe15f739f4f64b950e57b.
  Intended strict runner route verifies signed Ubuntu InRelease plus
  package index and requires the matching system library already installed;
  extracts only headers to scratch, no global package change. The actual
  runner failed that prerequisite. No further acquisition authorized.

Temporary branch push trigger removed. Linux JVM core recognition is
separate; no ALSA, ARM64 audio, actual PulseAudio service/device capture,
hardware privacy behavior, or SDK release support claimed. #21/#26/#31
remain open.
