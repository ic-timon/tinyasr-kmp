# Windows x64 JDK25 FFM experiment — blocked, not production

This branch-only experiment does not enable Windows on production main and
is not a supported Windows release. The ordinary core API is unchanged;
the projection alone changes JDK to 25 and uses explicit native access and
a private extraction root. No JNA is loaded.

- Standard Windows 2025 image `win25-vs2026 20261213.340.1` provided
  Temurin 25.0.5.1+2 without additional JDK acquisition. Early workflow
  attempts failed on version-output parsing; not SDK evidence.
- [53109470451](https://github.com/ic-timon/tinyasr-kmp/actions/runs/53109470451),
  exact bdf1a85d21a02fb47d63239a272bc5928fa0a66d: pinned Rust 1.98.0
  MSVC C archive 00ea49120bdda58fe26ae6e3f50f9bd949e798fcc6fcb8571120cce16de974dd,
  PE JNI DLL fc97c9baa8d02caea60495f830f1895bf550f785a756205664af7e961489c427,
  JVM JAR 1,230,265 bytes
  583eef95188e73ddb3b45fcaea3c98316ee6fd1c2f4073beb424275e23c5b62e.
  Actual source-free consumer rejected; captured stdout had been discarded.
- [53109858240](https://github.com/ic-timon/tinyasr-kmp/actions/runs/53109858240),
  exact 643042dd197ef159d0fa21fc776b694348ea3486: actual Windows FFM OS
  bootstrap reached verified kernel32 and restricted advapi32, token SID,
  elevated=true/adminMember=true, fixed NTFS volume. On hosted D: extraction
  root's ancestor, owner was not in the explicit trusted set. Rejected
  before TinyASR DLL native admission.
- [53110174949](https://github.com/ic-timon/tinyasr-kmp/actions/runs/53110174949),
  exact 4afc5745958745dab2e8968dce1ca1defa62491a: one explicit fresh
  runner-user-owned LOCALAPPDATA Temp C: staging directory, same gates.
  Repeated system/bootstrap/token/fixed NTFS proof; ancestor ACL writer
  rejected. DLL 0faccc3b1f2eb3b67413a56d28f2c48617726815a2b0f402ea408fb5b9a18201,
  JAR 1,231,123 bytes
  d6ff23028156e7371521b66dbc49dd12113802ad44cfaf2f68f5a682cc6ee640.
  No TinyASR DLL load or FILE/LIVE/close. Unicode model path and ordinary
  non-admin behavior remain unmeasured. No owner/ACL policy widening.

No release, trusted attestation, SDK runtime, security or non-admin PASS is
claimed. No native/model artifact uploaded. Temporary branch push trigger
removed. Further design needs independent review of a defensible Windows
trust boundary rather than simply extending the owner/ACL allowlist.
