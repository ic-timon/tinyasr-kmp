# G6-01: actual matching input fingerprints, differing archive bytes

**Related #20, still blocked.** No device, inference, native rebuild,
attestation, key/schema, builder, lock, workflow or host policy change.
Only bounded read-only failure diagnostics are extended. No manual
runner dispatch, artifact fetch/upload or new dependency.

## Actual hosted report

The ordinary automatic Mac compile-only run
[52839393174](https://github.com/ic-timon/tinyasr-kmp/actions/runs/52839393174)
on `6bd0d0f033d721ec8bf681a9db0ac3a43791c981` (post-#81 merge)
completed failure, inference skipped. Runner image macos27
20261216.0451.1, OS27.0.1 / 26A434. The #80 diagnostic is present,
complete 13,484-character JSON from the failed compile log:
`UNTRUSTED_FAILURE_DIAGNOSTIC_ONLY`, manifest key matches recomputation;
canonical report + LF SHA256
`bc8e825813ae1cb6b78f14ddaebb538a48155d077d6055309a30a007fa8411db`.
The original gate failure:
`unattested input key; verify-only requires committed archive digest`.

Compared the actual reported component fingerprints to the existing
actual local projected candidate manifest and file (not merely the
hypothesized inventory):

| Selected identity | Exact match |
|---|---:|
| Archive input components | 17/17 |
| Rust toolchain component digests | 5/5 |
| Rust executables (hashed relative names, byte SHA256 and size) | 2/2 |
| Rust compiler libraries | 6/6 |
| Rust target libraries | 59/59 |

Both reported/actual local input key
`cf68a74dd29b3f9eae6eeeff857e4588297fea17311d0d7e359ca0d79d0045d4`.
Actual hosted candidate archive SHA256
`c3b4efc3a5596ae1eb1a5ca88a1ab227ffb841a68ecbf5b4dd309c0643546b37`,
22,096,088 bytes; local projected candidate SHA256
`bcff676bb9076582524c7a6eb0f85a7a6e47784d16552b9b89e4784fc8bb3e5f`,
22,095,880 bytes. **Difference +208 bytes**, both reported/actual
393 objects, 39 exports. Local OS27.2.1/26B131. Same selected input
key provably does not imply the same archive fingerprint in these
observations; no raw hosted archive was acquired. Neither diagnostic
nor local projection self-attests a key.

Of the six *probe-only* component fingerprints, four are exact
(Xcode version text, clang version text, SDK settings, probe headers).
Two aggregates differ:

| Probe field (outside archive input key) | Hosted SHA256 | Local SHA256 |
|---|---|---|
| tools | f98f22832c37c44a2a2a2f1954b02433ec9927747f494dac896ce854ab8f0653 | 84400ab7a74bd80a43234e7e094ac776baae066fed1a958f7a68fcb78f9004f3 |
| link_deps | 8d792ca5c2a477d2e2103daf800f87eed7b3d637cc919211fc602d5ac32e0f86 | d4b4dec34e8b2c4c0ee4601fc0736cbc5d3a6d688a91c821e7269177ff64535d |

This narrows observations but does **not** establish which probe file
or archive member differs, or prove that the probe differences cause
the archive difference. Exact host/build-environment attestation
domain or other canonical reproducibility strategy requires owner
decision and independent byte reproduction. See
[Rust inventory projection](G6-01-rust-inventory-projection.md).

## Backward-compatible failure-only extension

The existing #80 initial diagnostic JSON is unchanged. The same
validated bounded read of the exact job-scratch manifest/archive now
also produces up to two separate untrusted diagnostic lines:

- `UNTRUSTED_PROBE_FILE_IDENTITIES_ONLY` (max 4 KiB), only the
  fixed allowlisted tools (clang/ld/nm) and link_deps identities
  (libLTO, clang_runtime, libSystem, Security and CoreFoundation
  TBD), already recorded in the native manifest. These are claimed
  probe identities, not independently executed tools or new archive
  build key inputs. No raw paths or version/environment values.
- `UNTRUSTED_ARCHIVE_STRUCTURE_ONLY` (max 28 KiB; both new lines
  combined max 32 KiB excluding fixed log prefixes). Strict bounded
  known-format BSD32 ar, one initial symbol index, ARM64 Mach-O
  object members. Validate ar magic, numeric header fields, extended
  names, payload boundaries and odd padding, reject path-shaped/
  traversal names, unsupported formats, malformed/truncated archive,
  invalid symbol index size/string references/member offsets, object
  header/architecture/type and bounded Mach-O load-command layout.
  Compare object count with manifest. No extraction, linking, raw
  member/archive output or tool execution. This is structural
  diagnostics, **not** complete symbol/link/relocation validation.
  Index payload is capped at 16 MiB and 65,536 entries, at most
  512 ar members, 128 load commands/object, 512-byte names. Existing
  manifest 128 KiB / archive 64 MiB / regular-file/no-symlink
  boundaries remain.

The structural line contains full SHA256 aggregate and contiguous
32-member group fingerprints (canonical ordered size/name/header/
payload/metadata series), index table/string-table hashes and counts.
Member name is hashed; ar framing hashes exact header, extended-name
block and alignment byte. Payload hash includes actual member bytes;
metadata hash is the bounded raw Mach-O header plus load commands
(or canonical index structure identity). No raw names, flags, path,
version, symbol text, private strings or bytes are emitted.
An implicit zero-based member-index array gives payload size and a
single packed tag: base64url without padding, four ordered first
8-byte SHA256 prefixes (name, ar framing, payload, metadata).
**Truncated 64-bit localization tags are diagnostic only**, never
security, fingerprint trust, digest acceptance or attestation.
Full group fingerprints retain the structural comparison. Decode a
tag offline using base64url with padding restored; split into four
8-byte sections. If the detail limit would be exceeded, omit all
individual tags and mark OMITTED_REPORT_BOUND; full grouped evidence
remains. If parsing fails, output only generic structure UNAVAILABLE,
retain the valid original and probe-file report; invalid/missing
manifest/archive still yields generic initial diagnostic UNAVAILABLE.
No result/receipt is promoted; original compile exception and
nonzero strict gate remain unchanged, success path unchanged.

## Actual read-only verification

Existing local projected A/B archive files independently produce
identical structural detail report, 28,270 characters, canonical
report + LF SHA256
`cd226b90a111e05bc528ca2719568e36b7d80eeae97d46aa7558ce4b077a7f46`.
The previous local trusted full-install archive produces identical
structural aggregates/groups/individual tags; key differs, bytes
identical. Local #80 report remains byte-identical
`db6ac749ff8bd9fb8643e4d90eb6ecc4dc3f4e01e78d793aa8b9903249daa0b1`.
The new probe-file report for that actual local full manifest is
1,006 characters, canonical report + LF SHA256
`9da92bcfe40bb8456b5b84e37511afb3c129324aaad57b50591868e79c4529f0`.
Combined detail payload 29,276 characters in this actual local
case; all 394 member tags retained across 13 groups, index 2,505
entries, string table 191,572 bytes with four-byte trailing padding.

| Local structural aggregate (full ordered series) | SHA256 |
|---|---|
| names | 615a93284207ef8d8cc5a098ea07c6fe08564e28e1ec2f036b3015bcd0f685f7 |
| ar framing | ec5d9ec3e5decfcd1cda239171d3314663104b55d5341b17ac8f06dae4058fa7 |
| payload | 7971c38319286062f03b146408ded77faad5a56b3a6c143502a0b134447f13dc |
| metadata | c6dcf378a1a98f5a6a09df16cde65a509d02d84d507956ad0b6c50ad2ad0beeb |
| payload sizes | 12e3ebc8a390a65d469a3d62997450237a507828c62d3ac13dcd91331c215073 |

Index payload SHA256
`9808afcfdce629b656a61468ceebf0e2b37f734ea0ec2106f51524897fc9c12e`.
No actual hosted structure or individual probe-file details yet;
next ordinary authorized automatic main compile can provide these
untrusted diagnostics if allocated and failure reaches this path.
No automatic promotion or new dispatch.

Actual local CI guard suite **21/21**; seven new synthetic structure
test methods with many subcases: payload-only, ar framing-only,
name and Mach-O metadata mutations localize the correct index/group
representation; valid index string change; malformed/truncated ar
numeric/layout/padding/name traversal, unsupported index/incorrect
offsets, corrupt object header/load commands, member/archive/report
bounds, candidate byte mismatch, missing/symlink/FIFO/oversize;
first report identical, generic fallback, same failed exit,
no compile receipt or unsafe raw log. No test archive is executed.

Final local Mac ARM64 network-denied run: 21/21 CI guards, 13/13 wrapper,
8/8 fixture, 17/17 strict trace tests, inert C ASan/UBSan PASS; actual
commonTest 58/58 (0 skips, aborts or failures) on clean code commit
`845fe28aa8a51bb223074092f4372cacc74e937f` using existing pinned isolated cache. Final
evidence-only commit changes no code. No native build or inference ran.
