# Windows x64 JVM: partial hosted development evidence

Related #39/#20/#22. The standard public-only Windows-2025 x64 runner
now builds the actual pinned C API and JNI DLL, and Kotlin Toolchain
generates a private KMP root/leaf publication. **Actual inference is
not passed**: the ordinary consumer reached the production loader and
was rejected. Do not claim Windows runtime support, signing, release,
or public publication. Windows ARM64, Native, audio and ModelStore
Windows filesystem/path behavior remain unverified.

The narrow shared JNI bridge uses Windows SRWLOCK and performance
counter only on _WIN32, preserving POSIX mutex/time and the same C API,
12 JNI methods and model limits. The JVM loader checks x64 PE32+ DLL
header and the exact same-artifact resource pair/digest before loading.
Windows private extraction uses local canonical paths and ACL
admission, allows current owner/SYSTEM/Administrators only for its
own extraction, refuses unsafe ancestry/other file types, no search
or reuse. Windows can lock mapped DLLs for JVM lifetime; cleanup
is best-effort for the exact private directory/file, including
delete-on-exit retry, not guaranteed immediate deletion. No actual
success or cleanup measured on this host yet.

## Actual hosted observations

All standard Windows-2025 runs used installed VS 2026 Developer
Prompt v18.13.0, exact Python3.14.7, Temurin21.0.12+8, pinned Rust1.98.0
host x86_64-pc-windows-msvc, Kotlin Toolchain0.15.0/Kotlin2.5.0.
Existing upstream source tree, lock and models as in
[Linux JVM](../linux-x64-jvm/README.md); no secrets, paid runners,
persistent cache, artifact/model upload or remote publication.

| Run | Actual outcome |
|---|---|
| [53065311348](https://github.com/ic-timon/tinyasr-kmp/actions/runs/53065311348) | pinned source byte mismatch on Windows checkout; corrected scoped Git core.autocrlf=false |
| [53065556823](https://github.com/ic-timon/tinyasr-kmp/actions/runs/53065556823) | pinned Rust actual archive built; MSVC MAX_PATH macro collision corrected without changing cap |
| [53065793426](https://github.com/ic-timon/tinyasr-kmp/actions/runs/53065793426) | native PE DLL and exports passed; system API-set import rejected pending explicit inspection |
| [53066169365](https://github.com/ic-timon/tinyasr-kmp/actions/runs/53066169365) | checked all 8 PE imports, actual Kotlin compile; local publication failed: backslashes in JVM Maven argument consumed by wrapper shell |
| [53066512383](https://github.com/ic-timon/tinyasr-kmp/actions/runs/53066512383) | drive-absolute slash-form private JVM home/Maven fixed publication; real ordinary application compiled and launched, returned typed Unsupported before successful recognition |

Latest exact run source `f386906d673595e69d44ff32b3d0843c5c14e700`.
Native MSVC toolset 14.52.37025, Windows SDK 10.0.26100.0. Exact 39 C API
symbols and actual 12 JNI exports, PE32+ x64 DLL, eight exact imported
Windows system/runtime DLLs (no arbitrary paths):

- api-ms-win-core-synch-l1-2-0.dll
- api-ms-win-crt-heap-l1-1-0.dll
- api-ms-win-crt-math-l1-1-0.dll
- api-ms-win-crt-runtime-l1-1-0.dll
- api-ms-win-crt-string-l1-1-0.dll
- kernel32.dll, ntdll.dll, vcruntime140.dll

Actual archive SHA256
`00ea49120bdda58fe26ae6e3f50f9bd949e798fcc6fcb8571120cce16de974dd`
matched the previous run. Latest DLL SHA256
`c4db96ba2a2647d57ad1c49b403569b3b3d78d1fe0d7eeaf420e577fd137cb7f`
differs from prior
`5bde9703fd259bc14c46fb8c3a16e4ea55ff7c627884041769b85660f3ef0961`.
No cross-run DLL reproducibility or signed provenance claim.
Actual private `top.aporia.tinyasr:tinyasr-kmp:0.0.1-windows-development`
root publication; verified JVM leaf JAR 1,217,992 bytes SHA256
`1e3c58d7de023d392fd6d53ab869b5b75f6448a975a1bc16ea46414c76d6e75f`,
exact packaged runtime pair and renamed public/bridge classes.
This is a private development coordinate, not alpha/release.

Existing English/VAD compressed and decoded SHA pins verified and
existing English PCM fixture 120,640 frames / 482,560 bytes
SHA256 `06cc04ae48489b7b21000a2c3bfb6f21d687757791824dd16a5288998aaeed3f`.
Actual ordinary repository-only consumer ran; it failed:

    top.aporia.tinyasr.AsrException$Unsupported:
    invalid or unavailable packaged JNI runtime: IllegalArgumentException

The precise loader admission branch was not observed because the
existing error sanitizer reports exception class only. Do not
infer ACL or PE success or weaken admission based on this.
FILE/LIVE/close success marker was not emitted. Further work requires
a specific safe loader gate diagnostic and an independently approved
bounded retry, not a bypass. The manual public-main-only workflow
removes the one-shot branch trigger. No recurring runs.
