# G6-01: local projected Rust inventory and hosted archive divergence

**Related #20; still blocked.** Two independent model-free local native
candidate builds narrowed the hosted input-key discrepancy, but did
not reproduce the hosted archive bytes. No attestation, builder,
toolchain, lock, workflow, native source or release change. No
network during candidate builds or dependency downloads, installation,
user-default cache, microphone,
model, actual device, SDK packaging or inference. The existing
strict gate remains authoritative.

## Measured reason for the different input key

Prior #80 records four actually allocated standard Mac runner builds:
[52789295697](https://github.com/ic-timon/tinyasr-kmp/actions/runs/52789295697),
[52803140250](https://github.com/ic-timon/tinyasr-kmp/actions/runs/52803140250),
[52821764612](https://github.com/ic-timon/tinyasr-kmp/actions/runs/52821764612),
[52827286168](https://github.com/ic-timon/tinyasr-kmp/actions/runs/52827286168).
Identical reported candidate key
`cf68a74dd29b3f9eae6eeeff857e4588297fea17311d0d7e359ca0d79d0045d4`
and archive SHA256
`c3b4efc3a5596ae1eb1a5ca88a1ab227ffb841a68ecbf5b4dd309c0643546b37`,
393 members, 39 exports, followed by verify-only unknown-key failure.
The #80 post-merge run
[52831620224](https://github.com/ic-timon/tinyasr-kmp/actions/runs/52831620224)
was canceled after about 15 minutes queued, without executing a step
or emitting the new diagnostics; no manual retry was requested.

Re-read only the existing project-owned Rust clone A/B used in G2-01
independent local attestation, and its Rustup metadata. Both actual
clones have identical selected inventory: 2 Rust executable files,
6 compiler dylibs, 60 host-target library files, 68 identities
(total 553,024,215 file bytes per clone); freshly computed SHA256/size
matches the existing verified local archive manifest in every group.
The scoped toolchain channel manifest date is 2026-08-20, minimal
profile lists rustc, cargo, rust-std and platform-specific rust-mingw.
The existing full clone includes 16 installed components. Mapping
the selected files to Rustup installed component manifests found:

| Selected file owner | Count |
|---|---:|
| rustc-aarch64-apple-darwin | 7 |
| cargo-aarch64-apple-darwin | 1 |
| rust-std-aarch64-apple-darwin | 59 |
| llvm-tools-preview-aarch64-apple-darwin | 1 |

The sole selected nonminimal file is
`lib/rustlib/aarch64-apple-darwin/lib/libLLVM.dylib`.
Its SHA256
`6da171ecd17bbe20b57b2e2d2e324b8fb2267117b504e864eb8b3012a71a6fec`
and size 139,564,208 match the separate compiler dylib
`lib/libLLVM.dylib`; the two are distinct regular files, not one inode
or a symlink. Removing only that target-inventory entry in an in-memory
copy of the existing locally attested input object reproduces the
exact hosted reported key cf68a74d…; no other field changed.
SHA256 of the projected canonical target-library map:
`f2b02816124ddddfb44552774e0dcdafb597fac75ebc1c050ec617aa712bf1ba`.

This is a precise, experimentally testable explanation of the
observed key difference, not a cryptographic hash collision or proof
of the actual hosted complete manifest. No independent official
minimal installation or package archives were found in the scoped
project-owned cache; the relevant Rustup downloads directory was
empty. The experiment below is a projection of verified *installed*
bytes, not a reproduction of the hosted official Rustup minimal
installation or validation of downloaded package contents.

## Actual isolated candidate builds

Host Mac ARM64, macOS 27.2.1 (26B131), Xcode27.2 (27B52), exact
Rust1.98.0 and Python3.14.7 pins. Hosted observed image
macos27/20261216.0451.1 used macOS27.0.1 (26A434), same Xcode version
label and identical Rust/Cargo version text. These are not equivalent
hosts by that label alone.

From each independent prior byte-verified clone A and B, created a
new physically distinct APFS scratch projection. Copied all regular
files with macOS clonefile and retained directory metadata/symlinks;
excluded the single optional target LLVM file **while copying**, not
by deleting any original or existing output. No external absolute
or escaping relative symlinks allowed. For each clone:

- 72,517 original relative entries; 72,516 projected entries,
  70,069 cloned regular files. Exact relative inventory difference
  is the one file. Every other entry has identical type, file
  size/mode or symlink target and resolved existence. Fresh selected
  identity checks match projected expected 2/6/59 byte identities.
- Copy exact committed builder, attestation table and lock files
  to new scratch project; cmp each copy against source. Existing
  pinned prepared public source copied into separate scratch; builder
  independently verifies locked exact source files and Cargo.lock.
- Run the unchanged native-build normal candidate build with
  `TINYASR_RUST_TOOLCHAIN_DIR` pointing only to the new projection and
  macOS sandbox denying all network operations. The existing C ABI
  link/version probe executes only `tinyasr_version()==10`, no model.

| Actual output | Input key | Archive SHA256 | Bytes |
|---|---|---|---:|
| Existing local full-install attested archive | 4983302686c9ab909dc575eb02e161470801a9e4c30cb56c2f4c942f1c925999 | bcff676bb9076582524c7a6eb0f85a7a6e47784d16552b9b89e4784fc8bb3e5f | 22,095,880 |
| Local projected candidate A | cf68a74dd29b3f9eae6eeeff857e4588297fea17311d0d7e359ca0d79d0045d4 | bcff676bb9076582524c7a6eb0f85a7a6e47784d16552b9b89e4784fc8bb3e5f | 22,095,880 |
| Local projected candidate B | cf68a74dd29b3f9eae6eeeff857e4588297fea17311d0d7e359ca0d79d0045d4 | bcff676bb9076582524c7a6eb0f85a7a6e47784d16552b9b89e4784fc8bb3e5f | 22,095,880 |
| Hosted candidate (prior logs only; no artifact access) | cf68a74dd29b3f9eae6eeeff857e4588297fea17311d0d7e359ca0d79d0045d4 | c3b4efc3a5596ae1eb1a5ca88a1ab227ffb841a68ecbf5b4dd309c0643546b37 | not measured here |

Both actual local projected archive files are byte-for-byte
identical to each other and to the existing trusted local archive
(`cmp`), 393 members, 39 exports, built-in ABI10 probe successful.
Their input objects are byte-equivalent to the original input object
with the one inventory entry omitted, and full link-probe identities
match each other and the existing local manifest. Fresh read-only
post-build SHA of both original full clones still matches all 2/6/60
identities, including the original LLVM target file. No changes
to the original toolchain caches. No hosted raw archive was fetched;
no hosted object-level comparison is possible. Local archive
member bytes need no differential analysis because the three actual
local archives match byte-for-byte. A first ad hoc comparison boolean
used a mistyped expected digest literal; subsequent direct cmp and both
actual manifest/file SHA256 comparisons above are the authoritative
checks and agree exactly.

The optional LLVM file accounts for the key change but **its absence
alone does not cause the hosted archive byte difference** on this
validated host. The same reported key admits different candidate
bytes across the observed local projection and hosted run: the key
by itself does not establish cross-host byte reproducibility. The
specific remaining OS/toolchain/compiler/environment-dependent cause
is unverified. The local projected key is *not* in the attestation
table even though archive bytes match the existing trusted different
key. Actual strict verify-only invocation on candidate A exits 1:
`unattested input key; verify-only requires committed archive digest`.
No candidate promotion or acceptance.

## Reproduce in approved disposable local scratch

Before any copy, verify both existing project-owned full toolchain
clones against the earlier locally attested manifest, and select a
new scratch destination per independent build. Never run Rustup or
edit any installed cache. Existing pinned prepared source only.

```sh
work="$(mktemp -d /tmp/tinyasr-rust-projection.XXXXXX)"
# From verified clean repository, archive unchanged committed producer inputs.
mkdir "$work/project"
git archive HEAD native-build/build.py native-build/archive-attestations.json \
  upstream.lock toolchain.lock.json rust-toolchain.toml | tar -xf - -C "$work/project"
# clone is an explicitly verified prior isolated full toolchain; prepared is
# the already verified G2-01 native input source, not an external checkout.
```

The copy uses Python shutil.copytree with symlinks=True, per-file
APFS clonefile(src,dst,0) (no fallback or deletion), and the ignore
callback below. Before/after inventory check must reject any
additional omission/change and any external symlink; selected files
must be hashed and compared to the prior input object minus the
single library entry.

```python
skip = Path("lib/rustlib/aarch64-apple-darwin/lib/libLLVM.dylib")
def omit(path, names):
    return {skip.name} if Path(path).relative_to(clone) == skip.parent and skip.name in names else set()
libc = ctypes.CDLL(None, use_errno=True)
clonefile = libc.clonefile
clonefile.argtypes = [ctypes.c_char_p, ctypes.c_char_p, ctypes.c_uint]
clonefile.restype = ctypes.c_int
def copy_new(src, dst):
    assert not os.path.lexists(dst)
    if clonefile(os.fsencode(src), os.fsencode(dst), 0) != 0:
        raise OSError(ctypes.get_errno(), "clonefile failed")
    return dst
shutil.copytree(clone, work/"toolchain", symlinks=True, copy_function=copy_new, ignore=omit)
shutil.copytree(prepared, work/"source", symlinks=True)
```

Actual unchanged build and expected strict negative (network denied
for both, use exact pinned host tools):

```sh
export TINYASR_RUST_TOOLCHAIN_DIR="$work/toolchain" PYTHONDONTWRITEBYTECODE=1
(cd "$work/project" && sandbox-exec -p '(version 1)(allow default)(deny network*)' \
  python3 native-build/build.py build --source "$work/source" --target macos-arm64 --output "$work/candidate")
# compare actual manifest identity, sha256 and cmp with existing local archive.
# Expected exit 1, not a verification pass:
(cd "$work/project" && sandbox-exec -p '(version 1)(allow default)(deny network*)' \
  python3 native-build/build.py build --source "$work/source" --target macos-arm64 --output "$work/candidate" --verify-only)
```

## Next decision (not implemented)

- Await the existing automatic standard hosted compile's bounded
  #80 diagnostic to confirm actual hosted manifest component hashes,
  especially probe identifiers outside archive key. No new inference
  or manual dispatch without owner approval.
- A separately approved matching hosted optional component set
  (llvm-tools-preview pinned to 1.98.0, requiring a download) predicts
  the existing local key but does **not** predict the correct archive
  bytes: the projected test shows that removing the one file did not
  change local output. Existing verify-only must still reject any
  unknown key or mismatched archive.
- Or separately approve independently acquiring the official pinned
  minimal packages (not present in scoped cache) and controlled
  isolated reproduction on appropriate hosts, comparing actual
  archive bytes and bounded member fingerprints. Same-key/different-
  bytes remains a reproducibility blocker until exact independently
  verified evidence determines appropriate host/toolchain strategy.
  No record can be added merely from repeated hosted logs, a reported
  key, or this local projection.

No P4/P5, release or cross-platform support claim follows.
