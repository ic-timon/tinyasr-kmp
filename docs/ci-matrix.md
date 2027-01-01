# G6-01 rolling CI validation

[Machine-readable matrix](../ci/matrix.json). This is a rolling engineering
gate, not a support or release declaration. Start with the actual Mac ARM64
JVM artifact and strict reference inference already demonstrated locally
(G2-03), then attach independent platform gates as they are proven. A skipped,
not requested, blocked or failed inference is **not** a green inference.
CommonTest, compile, package inspection and actual inference are distinct
results; do not substitute one for another.

## Owner-approved v0.1 Mac acceptance baseline

On 2026-12-31 at 13:31 (UTC+08), Timon selected the fixed local Mac
ARM64 environment as the v0.1 Mac acceptance baseline. Use actual
macOS 27.2.1 (26B131), Xcode 27.2 (27B52), the existing pinned tools,
native archive attestation and locked fixtures. On each candidate
commit retain separate actual commonTest, production build,
artifact/attestation and strict inference evidence; the existing
acceptance criteria are unchanged. The four local gates passed on
exact main `e6361dd521b7568d0d54881d7156fcd0414eacc4`; the independent
internal JVM friend consumer is not the ordinary public SDK
consumer, nor a substitute for separate Native, audio/privacy or
release gates. See [decision and complete evidence](evidence/G6-01.md#owner-approved-v01-local-mac-baseline).

GitHub Hosted Mac remains a distinct follow-up **blocked**, not a
pass and not a further prerequisite for verified local development
on this baseline. The strict admission/attestation gates remain unchanged. Keep #20 open, no dependency unlock or publishing
authorization from this clarification. Android physical arm64,
real x86_64 emulator, strict same-device C/JNI and other-platform
acceptance remain unchanged.

## Workflows and authority

| Workflow / lane | Trigger | Actual proof |
| --- | --- | --- |
| Common validation | pull_request and main push, standard ubuntu-24.04 | model-free Python guard/fixture/strict Android trace validation, inert C trace-writer regression using preinstalled clang; actual common Kotlin sources and tests projected unchanged into isolated JVM-only Amper graph, real checked-in JVM bootstrap actual, exact compiler/dependencies. No native runtime or Linux ASR claim. |
| Trusted rolling platform / compile-artifact | main push excluding only known informational docs and optional model-pack-only changes; manual dispatch on main with Mac JVM selected and inference off | actual production `./kotlin build -m tinyasr-kmp -p jvm`, attested Rust archive, production JNI dylib, real JAR and resource/ABI/digest/exports/closure checks. Inference explicitly NOT RUN / NOT PASSED. |
| Trusted rolling platform / real-inference | explicit manual main dispatch with Mac JVM + inference on | fresh compile/artifact plus six verified official public models, five same-mode reference cases (English, Mandarin, Cantonese, silence, long replace/tail) through actual packaged JVM resource and the existing independent internal friend consumer; no model or fixture skip, no tolerance change. |
| Pending/blocked target | manual main dispatch, other target or non-main ref | explicit failed BLOCKED status and reason, not scheduled on unsupported/paid runner. |

Trusted workflow is not invoked by arbitrary PR code. A development-only
push trigger was used once on the initial review head for a real hosted
validation request and removed from the final workflow. That standard
Mac job was queued without allocation and canceled after an eight-minute
bound; initial hosted Mac validation was blocked. Subsequent automatic
standard Mac main compile-only runs allocated a runner and failed the
unattested archive input-key gate; see [failure diagnostics](evidence/G6-01-hosted-archive-diagnostic.md).
The hosted Mac gate remains blocked; do not manually dispatch again
until the next owner-approved opportunity. Automatic main compile/artifact
checks ignore only README.md, ROADMAP.md, CONTRIBUTING.md, docs/status.md,
docs/platform-matrix.md and the independently validated model-packs
tree when those are the only changed paths. Every other changed path,
including unknown future files, still triggers the strict gate.
Manual main strict compile/artifact and explicit strict inference
dispatch are unchanged. A path-ignored change is not a pass of the
strict hosted gate. Every job/caller/reusable lane checks the event's public
repository boolean strictly (missing/null is not public) before allocation;
the reusable lane also checks main ref, event and requested inference mode.
On failed Mac compile, a bounded fixed-schema candidate fingerprint report
may diagnose differing native key components; it is explicitly untrusted,
never a receipt or relaxation of verify-only. The later actual hosted
same-input/different-bytes failure and bounded separate probe-file/structural
diagnostics are described in [G6-01 archive structure evidence](evidence/G6-01-hosted-archive-structure.md).
The subsequent actual member-level comparison and narrow own-crate
Mach-O detail are [recorded separately](evidence/G6-01-hosted-own-object-diagnostic.md);
no root cause or attestation follows from these records.
No authorizations for private-repository billing; if visibility changes
while an already admitted run is queued, cancel that run before allocation.
It uses public pinned sources/fixtures, not external secrets. PR workflow has only read contents permission, no persisted
checkout credentials, no `pull_request_target`, model pulls or publication.

The official GitHub runner reference lists `ubuntu-24.04` and `xcode-27`
as free standard hosted runners for public repositories:
[runner specs](https://docs.github.com/en/actions/reference/runners/github-hosted-runners),
[billing/usage](https://docs.github.com/en/actions/concepts/billing-and-usage).
The exact repo was confirmed PUBLIC, Actions enabled, no settings changed.
No paid/larger/self-hosted runner, artifact upload, remote cache, model
distribution, remote publication or signing credential. Workflow logs and
small job summaries only. GitHub's image label fixes the OS family, not an
immutable image revision/version; actual ImageOS/ImageVersion, OS, architecture
and exact Xcode build are output. Do not treat another macOS 27 patch as
identical to the original Mac host. A tool/ABI/strict-inference mismatch fails;
do not silently substitute versions or lower a tolerance.

## Fixed tools and local cache identity

Use `toolchain.lock.json` (unchanged, because it is included in native
archive keys), including Toolchain 0.15.0 verified wrapper/archive SHA,
Kotlin 2.5.0, Temurin 21.0.12+8 and Python 3.14.7. Mac builds require ARM64
macOS 27 and Xcode **27.2 (27B52)** exactly and Rust/Cargo 1.98.0;
native script independently verifies compiler/stdlib/linker/fresh link and
the committed archive attestation. Actions pinned to official full SHA in
`ci/matrix.json`; exact setup Python/Java versions; Rust pinned installed
only in disposable GitHub runner scratch, not on contributor machines.
The [Xcode-27 image](https://github.com/actions/runner-images/blob/main/images/macos/xcode-27-arm64-Readme.md)
is rolling. The visible 20261216.0451.1 image has macOS 27.0.1, Xcode 27.2
installed not default, default JDK/Python/Rust different; explicitly select
the fixed versions and fail if absent.

Per-job local-only cache namespace includes exact lock/wrapper/build
metadata, CI script/matrix, OS/architecture/image version, and lane.
The existing public-only Linux common job runs the offline Android trace
regressions against committed historical evidence and synthetic mutations.
Its separate C trace writer test uses explicitly inert declarations/stub
and preinstalled clang with ASan/UBSan. Missing compiler or sanitizer
support fails rather than downloading a dependency. This mode is not
a real pinned ABI or Linux native performance/runtime check; the separate
`--header` test still verifies exact upstream bytes on authorized local
inputs. No additional runner, setup action or upload.
No Actions cache restore/save, shared artifact storage, or artifact trust
from an earlier run. Compile/artifact receipts retain exact current commit,
cache key, JAR SHA and stage; stale/missing or altered receipt/artifact is
not a pass. This assumes an exclusive trusted local job workspace, not
protection against a writer with access to both source and every receipt.

## Local development entry points

With the pinned tools already present and an exclusive disposable work
root, no installs, browser, global MavenLocal or device:

```sh
work="$(mktemp -d /tmp/tinyasr-ci.XXXXXX)"
python3 -m unittest discover -s ci -p 'test_*.py' -v
python3 -m unittest discover -s scripts -p 'test_test_project.py' -v
python3 -m unittest discover -s tests/fixtures -p 'test_*.py' -v
python3 -m unittest discover -s spikes/g2-06-android-runtime -p 'test_*.py' -v
python3 spikes/g2-06-android-runtime/test-reference-v2.py --synthetic-header
python3 ci/validate.py common-test --work "$work/common"
python3 ci/validate.py compile --work "$work/mac" --source /path/to/pinned/source-checkout
python3 ci/validate.py artifact --work "$work/mac"
python3 ci/validate.py inference --work "$work/mac" --models /path/to/verified/authorized/models
```

Run with actual pinned Temurin, Python, Xcode, `TINYASR_RUST_TOOLCHAIN_DIR`
from developer setup. If an already isolated prior project scratch cache
is available, each command accepts `--local-cache /tmp/.../Kotlin` with
explicit isolated `KOTLIN_CLI_BOOTSTRAP_CACHE_DIR`; CI never uses this option.
Every positive gate rejects tracked or untracked dirty checkout changes;
all common, producer and inference sources are copied from a committed
`git archive HEAD` snapshot, never ignored working-tree content. Fresh
output/work root required after changing commit or inputs; no silently
reused success. The common projection deliberately tests only production shared code, not proposal or spike code. It generates an explicitly Unsupported platform model actual only in scratch (no native/runtime proof). Inference copies the
actual JAR into a disposable test-only Maven coordinate with a minimal
synthetic locator POM, not a real publication or P5 proof. The existing
source-free friend consumer checks strict same-mode committed C references,
actual artifact loader/rejections and lifecycle. No model assets are in
the artifact or Maven repository. If explicit model cache is missing,
corrupt or unverified, inference exits nonzero. `fetch-source` and
`fetch-models` are explicit pinned public-input acquisition commands for
the trusted CI job only; they are not implicit build steps.

## Pending expansion

Native Mac / Apple, final Android AAR/AGP and host tests, x86+arm physical
Android runtime, Linux/Windows desktop, Web/Worker sidecar and real browser
runtime are separate future lanes. An unsupported lane has no green result.
Android #19 remains blocked: arm64 16KiB emulator is not physical arm64 or x86 runtime. Full same-device C/JNI strict V2 must run on required targets. Owner 14:30 UTC+08 directs finite existing fixture SDK regression; cross-host English timestamp and material Cantonese differences remain diagnostic, not a large ASR benchmark/release gate. Existing comparator is unchanged. The 1,098
Kotlin 2.5/D8 metadata warnings and minified/R8 and actual independent Kotlin
consumer compatibility are #22/#41 gates. No promise of full release
aggregation, iOS physical, browser or mic support. See
[G2-06 evidence](evidence/G2-06.md) and [G8 recording evidence](evidence/G8-01.md).
