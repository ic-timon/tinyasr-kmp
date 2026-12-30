# G6-01 follow-up: offline common-job regression and test entry cache isolation

Related to #20, still partial. Existing public-only standard
`ubuntu-24.04` common job gains exactly two commands in the existing
offline test step; no new runner, setup/action/dependency download,
cache upload, model/device, artifact, secret, or publication. The
actual commonTest step and all trusted Mac lanes/event guards remain
unchanged. No manual dispatch or new hosted Mac allocation. This is
not a Linux ASR/native artifact or real-inference result.

## Safe test entry correction

During prior #78 work a `scripts/test-project.py --help` invocation
unexpectedly forwarded help to the vendor wrapper; the wrapper
attempted its default user bootstrap fetch before help. The invocation
was aborted; no residual named download files were identified, although
the default cache directory's modification time changed. No restoration
or deletion of existing user cache content is attempted.

The test entry now handles `-h` / `--help` locally before environment
setup, cache creation or subprocess start, including mixed option
forms. Absent/empty `KOTLIN_CLI_BOOTSTRAP_CACHE_DIR` now selects ignored
project-local `.test-cache/kotlin-bootstrap`, never the vendor's
normal default. Explicit absolute independently selected isolated
cache paths may reuse pinned bytes; preserve the exact provided path
and do not recreate or delete prior cache contents. Reject relative
or traversal paths, symlink/junction leaf or ancestry (except verified
macOS system /tmp and /var aliases), non-directory existing paths,
and conventional vendor-default cache location/ancestor/descendant.
Independent review identified physical aliases of the default path and
Darwin canonical Unicode spellings that bypassed the initial lexical
check. The correction compares lexical and resolved default candidates
(effective HOME and POSIX login account), NFD/casefold spelling on
Darwin and existing endpoint/ancestor filesystem identities. Python
3.14 realpath(ALLOW_MISSING) allows genuinely missing paths but fails
closed on loops or resolution errors before any cache writes. A second
independent review found that implicit/empty project bootstrap selection
also needed the default-alias exclusion (including a dangling alias to
its target, parent or child). Both selected paths now use the same
exclusion before creating any directory. Only
relevant path metadata is checked; no cache contents are read.
The explicit path is a caller's selection of a trusted isolated cache,
not an arbitrary shared cache or user directory. This is an exclusive
workspace/path check, not protection against another writer mutating
contents. No vendor wrapper modifications. Browser cache remains
local with GC disabled.

These controls isolate bootstrap, not a network-free guarantee when
an actual first build needs pinned bytes. Raw vendor wrapper invocations
still need an explicitly selected isolated bootstrap path. Windows
launcher remains untested.

## Offline CI addition

The existing common job now executes:

```sh
python3 -m unittest discover -s spikes/g2-06-android-runtime -p 'test_*.py' -v
python3 spikes/g2-06-android-runtime/test-reference-v2.py --synthetic-header
```

The former checks strict packet/parser and complete runtime schedule
comparisons, historical hashes, and malformed/changed synthetic data.
The actual historical cross-host mismatches are still failures, and
historical full direct FILE schedule remains unmeasured; offline
regressions verify these expected statuses rather than claiming
runtime parity. The latter runs the actual v2 C trace writer with
explicitly synthetic minimal declarations and inert implementation
only, using preinstalled clang and ASan/UBSan. Compiler/sanitizer
absence fails the step, never requests an install. It is not an
upstream header/native ABI attestation or real inference. The separate
`--header /path/to/pinned/include/tinyasr.h` mode continues to check
exact upstream header SHA; the synthetic file fails this path, and
both flags together reject. No production code, native archive or
license policy changes.

## Actual local verification

Mac ARM64 macOS 27.2.1 (26B131), Python 3.14.7, Apple clang 21
(clang-2100.4.1.1), pinned Temurin21.0.12+8 and Kotlin
Toolchain0.15.0/Kotlin2.5.0, existing isolated caches.

- Existing CI guard tests: **8/8**, including workflow pin,
  public-only guard, one standard Ubuntu lane, no artifacts/cache,
  both new exact offline commands and retained real commonTest.
- Wrapper environment tests: **13/13**, including actual no-write local
  help subprocess with inert trap vendors and isolated fake HOME
  (no vendor invocation, no cache or changed tree), explicit cache
  preservation, bootstrap child env, absent/empty default, symlink
  leaf/ancestry, conventional default parent/child rejection, fake HOME leaf/ancestor/
  dangling physical aliases, effective/account HOME override, actual
  Darwin NFC/NFD and case aliases plus inode ancestry, cycle and
  metadata denial before writes, implicit/empty selection and default
  alias target/parent/child. All checks use fake account/default
  paths; no external cache mutation, unchanged browser GC isolation.
- Existing fixture tests: **8/8**; pinned PCM byte hashes verified.
- Strict Android schedule/regression tests: **17/17**, includes
  synthetic-header-as-real and mutually exclusive flags.
- Actual C writer + inert stub normal test command with synthetic
  declarations, ASan/UBSan, exact null/tail/phase/Unicode/escaping:
  PASS. Separate existing exact upstream header SHA256
  `56637eb7785bbe79e38f97dc445ff47773f4f24ae1aa18bf379d1aec177962d5`
  mode also PASS, no actual inference. No native runtime loaded.
- Actual commonTest on clean committed source at
  `752cba1d6df0ab4765754ff7a35a228b2e98ac31` and repeated after
  alias-exclusion correction at
  `ea25de39bcfcec9fb1c3016497f8cfb376690842`, and after implicit
  default alias correction at `b3b239193e05d91af76eecd9f3aacda6de08d028`: **58/58** each,
  no skips/aborts/failures, existing exact isolated pinned bootstrap
  path forwarded to the wrapper and local browser GC disabled. Ran
  with macOS sandbox explicitly denying all network operations so
  no downloads could occur.

Reproduction (existing exact tools and approved, independently
selected isolated prior cache; no vendor help needed):

```sh
work="$(mktemp -d /tmp/tinyasr-ci.XXXXXX)"
python3 -m unittest discover -s ci -p 'test_*.py' -v
python3 -m unittest discover -s scripts -p 'test_test_project.py' -v
python3 -m unittest discover -s tests/fixtures -p 'test_*.py' -v
python3 -m unittest discover -s spikes/g2-06-android-runtime -p 'test_*.py' -v
python3 spikes/g2-06-android-runtime/test-reference-v2.py --synthetic-header
# If already available, verify exact upstream header through the separate path:
python3 spikes/g2-06-android-runtime/test-reference-v2.py --header "$archive/include/tinyasr.h"
# On the validated Mac, enforce no network for warm-cache local commonTest:
export KOTLIN_CLI_BOOTSTRAP_CACHE_DIR=/path/to/approved/isolated/bootstrap
export PLAYWRIGHT_BROWSERS_PATH="$work/browser" PLAYWRIGHT_SKIP_BROWSER_GC=1
sandbox-exec -p '(version 1)(allow default)(deny network*)' \
    python3 ci/validate.py common-test --work "$work/common" --local-cache /tmp/approved-existing-scratch/Kotlin
```

The hosted standard Linux common lane may independently exercise this
PR under existing public authorization; its results must identify actual
checkout SHA, not substitute this local Mac run. Hosted Mac allocation
and actual strict inference remain blocked; no manual dispatch.
