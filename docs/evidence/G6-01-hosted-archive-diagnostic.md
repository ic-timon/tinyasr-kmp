# G6-01 follow-up: hosted archive input-key mismatch

**Related #20, still blocked.** Existing automatic public standard Mac
compile-only main workflow has since obtained runner allocation, but
the production package gate correctly rejects the unknown input key.
No manual dispatch, new runner, release or inference was requested.
No attestation record or native builder bytes changed.

## Actual hosted failure, read-only logs

Four independently completed automatic main runs on
`xcode-27`, runner image `macos27 20261216.0451.1`, macOS 27.0.1
(26A434), Xcode 27.2 (27B52), Rust/Cargo 1.98.0, emitted the
same candidate native archive key and byte fingerprint before the
package/verify-only step failed:

- [52789295697](https://github.com/ic-timon/tinyasr-kmp/actions/runs/52789295697)
  (commit 295bc32).
- [52803140250](https://github.com/ic-timon/tinyasr-kmp/actions/runs/52803140250)
  (commit d414901).
- [52821764612](https://github.com/ic-timon/tinyasr-kmp/actions/runs/52821764612)
  (commit 942861f).
- [52827286168](https://github.com/ic-timon/tinyasr-kmp/actions/runs/52827286168)
  (commit 558a299).

Reported candidate:

- input key `cf68a74dd29b3f9eae6eeeff857e4588297fea17311d0d7e359ca0d79d0045d4`
- archive SHA256 `c3b4efc3a5596ae1eb1a5ca88a1ab227ffb841a68ecbf5b4dd309c0643546b37`
- 393 archive members, 39 exported symbols (native builder log).
- Exact recorded failure: `unattested input key; verify-only requires committed archive digest`.

This repeatability is useful diagnostic evidence, **not a new
attestation**, accepted native artifact, ABI parity claim or real
inference. The existing independently verified local Mac record is
key `4983302686c9ab909dc575eb02e161470801a9e4c30cb56c2f4c942f1c925999`,
archive SHA256
`bcff676bb9076582524c7a6e47784d16552b9b89e4784fc8bb3e5f`,
22,095,880 bytes. No substitution or verification relaxation.

The later automatic run
[52829617865](https://github.com/ic-timon/tinyasr-kmp/actions/runs/52829617865)
(commit 76c8ea1) was still queued at inspection, with inference
skipped; no outcome or newer candidate is inferred.

## Narrowed cause, not a proven individual file

The Mac archive key schema 2 includes source/lock/builder identities
and Rust archive tool identity: verbose Rust/Cargo version strings,
compiler/Cargo executable byte identities, compiler dylib inventory
and target library tree identities. Xcode, clang, linker, SDK settings
and link-probe fingerprints are checked separately; they are **not**
components of this archive input key. The current builder,
upstream.lock, toolchain.lock.json and rust-toolchain.toml SHA256 and
sizes exactly match the existing verified local manifest; these
files and the committed attestation table are unchanged relative to
the hosted failed commit. The actual verbose hosted Rustc version,
commit, LLVM version, target and Cargo version text match the local
manifest. Source is prepared with its existing locked file checks.
This strongly narrows the difference to Rust toolchain binary/library
byte identity or inventory, rather than version-string or Xcode
image-label mismatch. The precise different component is **not**
observable in those public logs. The earlier local attestation used an
isolated clone of an existing installed Rust toolchain; the hosted
workflow provisions a fresh minimal Rustup toolchain. This is a
difference in installation provenance, not proof of a particular
library/executable difference.

## New diagnostic on production compile failure only

The existing `ci/validate.py compile` catches only the failed build
call, inspects the exact expected Mac native output beneath that
job-local scratch root, logs a bounded canonical
`UNTRUSTED_FAILURE_DIAGNOSTIC_ONLY` record, and rethrows the original
failure. No receipt, attestation, retry, sign, link, execution,
archive upload, or recovery on failure. The successful compile
receipt/verification path is unchanged. No workflow change.

Diagnostic reader rejects symlink/unsafe/nonregular manifest and
archive paths in the expected output subtree. Limits: manifest
128 KiB; candidate archive 64 MiB (streamed hash only); 128 entries
per variable library map; serialized report 32 KiB. Exact manifest,
input, file, source-path, Rust and probe schemas and identity record
types; hash/size shapes, expected fixed build-flag/environment
templates, duplicate keys, non-finite/float values, bad input-key
reconstruction and damaged candidate bytes fail closed. Unexpected
fields or a missing/oversized/damaged file yield only a generic
UNAVAILABLE message, never raw errors or paths. The existing job
workspace is trusted/exclusive; this is not defense against a
concurrent writer changing both data and code.

The record contains only fixed allowlisted field names and canonical
SHA256 fingerprints. Rust binary/compiler-library/target-library
identities are keyed by the SHA256 of the canonical relative file
name, not logged as raw names. Separate probe-component digests are
explicitly outside the archive key. Candidate archive SHA256/size are
recomputed from the local file and required to match the adjacent
manifest for consistency, **not** independently trusted. The
candidate key is recomputed and must match the manifest. No source
contents, arbitrary paths, raw manifests, raw flags, environment
values, raw version text, private file names or raw archive bytes
are emitted. No report is uploaded or committed to an attestation
table. Fixed canonical encoding is JSON sorted keys, compact
separators, ASCII escaping and one trailing LF, matching the builder.

## Local verification and comparison baseline

Using the existing, independently verified earlier local Mac output,
read-only diagnostic produced 13,646 characters, SHA256 of report
plus LF `db6ac749ff8bd9fb8643e4d90eb6ecc4dc3f4e01e78d793aa8b9903249daa0b1`.
The reader's own label remains untrusted even for this known key.

| Local canonical component | SHA256 |
|---|---|
| input tool_identity | 8f3928d9d2e9c7973085388fafc94b49881de38ea65c510a079d1f09c2f4b98f |
| rustc | a7c8471c2fc60ccb231f840a661665b35fe4d5d10f8579e92fa1f458eaa571d9 |
| cargo | e6d5728fce268bbf2a1bb44d34a1f116c866ebba10cebcde60b2182448a43c07 |
| rust_binaries | bc4a37b48684853c15aa252b77703b48ea7ef7eb62556a0a9de2b17ddd2263b2 |
| rust_compiler_libraries | 2346e1468c3d36ded050d5274ae7c01043167e4f78508419214dbbdf2eedb8e8 |
| rust_target_libraries | 411987d035e5c2c48572f3f42f14c119c0553f2f5e5039946df8c29d7584346a |

For an explicitly authorized existing local scratch build with its
exact `producer-build` subtree, compare to an eventual hosted
failure log using the same bounded reader:

```sh
python3 - "$work" <<'PY'
import sys
from pathlib import Path
sys.path.insert(0, "ci")
import archive_diagnostics as d, validate as v
print(d.inspect(Path(sys.argv[1]), v.NATIVE, v.UPSTREAM))
PY
```

The label is always UNTRUSTED. Compare component fingerprints and
per-file name-hash/identity sets before deciding how to independently
rebuild/verify an exact candidate; do not turn any hosted log or
adjacent metadata into a committed attestation.

Actual device-/network-free Python CI guard suite:
`python3 -m unittest discover -s ci -p 'test_*.py' -v` **14/14**,
six new test methods with synthetic positive and many negative
subcases: component mutation isolation; malformed/duplicate/schema/
oversize/path/identity issues; missing/symlink/ancestor/FIFO and
archive mismatch; original compile failure exception, no receipt,
no raw path/secret log; success path never invokes diagnostics.
Actual local baseline above was an existing artifact, read and
hashed only; no new native build, device, or distribution.

Final local verification on Mac ARM64, pinned tools and existing isolated
cache with macOS sandbox denying all network operations: CI guards 14/14,
wrapper 13/13, fixtures 8/8, Android strict 17/17, preinstalled clang inert
C trace writer ASan/UBSan PASS; actual commonTest 58/58, zero skips/aborts/
failures on clean code commit `1ac4a49c0781b180f910e9ab78ae33bc3f6272fc`. No native ASR/packaging
execution or new downloads. Final evidence-only commit does not change code.
