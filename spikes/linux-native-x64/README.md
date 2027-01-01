# Linux x64 Kotlin/Native source preparation (blocked)

Related #38/#20/#22. **No Linux Native compilation, cinterop link,
actual fixture execution or support claim.** The actual standard
Linux x64 JVM proof remains [separate](../linux-x64-jvm/README.md).
No new dependency/model archive acquired, no hosted Native job
dispatched, no binary or fabricated attestation.

## Existing exact Kotlin 2.5 toolchain metadata

The already verified pinned Kotlin/Native 2.5.0 distribution's
konan/konan.properties declares the Linux x64 target sysroot,
LLVM dev/user variants, libffi and lldb, under the official dependency
URL https://download.jetbrains.com/kotlin/native.
Read-only official metadata lookup (HEAD and small checksum sidecars):

| Fixed component | Compressed bytes | Official checksum / availability |
|---|---:|---|
| [K/N prebuilt 2.5.0 Linux x86_64](https://repo.maven.apache.org/maven2/org/jetbrains/kotlin/kotlin-native-prebuilt/2.5.0/kotlin-native-prebuilt-2.5.0-linux-x86_64.tar.gz) | 221,863,291 | SHA1 d0fb9a734cfe6fa3f41278b9185db4121cd2272e; SHA256/512 sidecars unavailable |
| x86_64-unknown-linux-gnu-gcc-8.3.0-glibc-2.19-kernel-4.9-2.tar.gz | 101,793,914 | SHA256 a048397d50fb5a2bd6cc0f89d5a30e0b8ff0373ebff9c1d78ce1f1fb7f185a50 |
| libffi-3.2.1-2-linux-x86-64.tar.gz | 56,412 | SHA256 9d817bbca098a2fa0f1d5a8b9e57674c30d100bb4c6aeceff18d8acc5b9f382c |
| lldb-4-linux.tar.gz | 52,150,087 | SHA256 b1e145c859f44071f66231cfc98c8c16a480cbf47139fcd5dd2df4bf041fdfda |
| llvm-21-x86_64-linux-dev-116.tar.gz | unavailable | official URL redirect final HTTP404; SHA256 unavailable |
| llvm-21-x86_64-linux-essentials-116.tar.gz | unavailable | official URL redirect final HTTP404; SHA256 unavailable |

Known available size total 375,863,704 bytes **excluding unavailable
LLVM**. This exceeds the existing ≤50MB routine dependency approval.
The [official Ubuntu24.04 runner inventory](https://github.com/actions/runner-images/blob/main/images/ubuntu/Ubuntu2404-Readme.md)
lists Kotlin 2.4.21 and Clang 16/17/18, not this exact Linux K/N2.5
and LLVM21 toolchain; no exact preinstalled component evidence.
Do not substitute versions or assume the JetBrains endpoints will
be available on the runner. The exact missing LLVM is the primary
blocker; no acquisition authorization sought for an incomplete batch.

## Source-only development projection

Run `python3 spikes/linux-native-x64/prepare.py /tmp/<new-private-directory>`
from a clean committed checkout. This generates the one-target KMP
library and ordinary consumer sources for later use, with the real
existing Toolchain generated cinterop registration and unchanged
public common API, POSIX NativeTransport, POSIX model open and zlib
inflater bytes. Linux ModelStore is explicitly Unsupported in this
slice (Apple SHA uses CoreCrypto; no fake SHA/new crypto dependency).
The planned raw explicit-language example does not need ModelStore/LID.
Default production platform declarations remain unchanged.

The registered native input directory is deliberately absent until
an actual same-host fresh pinned Rust archive and header/source pins
can be validated. No fake .def/archive is generated here. A future
actual Linux cinterop definition must use the existing exact headers,
same verified static archive, binding package registration, appropriate
Linux linker flags and no external library lookup. The Kotlin/Native
default sysroot declares glibc2.19, while the real JVM Linux x64
artifact required GLIBC_2.39; actual static native link and dynamic
dependency/ABI checks must establish the result (do not assume older
glibc compatibility or mix unverified sysroots).

Only after exact official tool dependencies and scoped acquisition
are approved can a standard public Ubuntu24.04 x64 lane execute
the real KMP producer, independently consume the local root coordinate,
and run the existing small English FILE/LIVE/close fixture. Need
actual static archive attachment, ELF machine/link dependencies,
same-mode comparable outputs and lifecycle proof for #38, no
large ASR matrix or release claim.
