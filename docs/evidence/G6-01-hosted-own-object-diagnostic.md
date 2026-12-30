# G6-01: actual archive member localization and targeted own-object diagnostics

**Related #20; still blocked.** No native rebuild, device, inference,
attestation, archive key schema, toolchain, builder, lock, workflow
or host policy change. No manual run or hosted archive/source
acquisition. Only a bounded read-only extension of an existing failed
compile diagnostic; original gate and prior reports stay unchanged.

## Actual #82 automatic hosted result

Public log for [52849280336](https://github.com/ic-timon/tinyasr-kmp/actions/runs/52849280336)
at `84ee1e2aa1bd27aeda533a5676c9f6ed781f52d6` (post-#82 merge)
completed failure, inference skipped. Mac standard runner image
macos27 20261216.0451.1, OS27.0.1/26A434. Actual original failure:
`unattested input key; verify-only requires committed archive digest`.
All three prior diagnostic records are complete:

| Actual hosted record | Characters | Canonical SHA256 + LF |
|---|---:|---|
| input | 13,484 | bc8e825813ae1cb6b78f14ddaebb538a48155d177d6055309a30a007fa8411db |
| probe files | 1,006 | cc53dd06db7ead8a0230c5ca2d3531d583e245bffd6f3c26513fe484990db35f |
| structure | 28,270 | 9b28f6ba4b2aeeb8d8335f2d728f3da04be9a47ed1d68eef8cd6908ca882078b |

Same as [previous observed selected inputs](G6-01-hosted-archive-structure.md):
17/17 archive input-component digests, 5/5 Rust component digests,
all 67 selected Rust file identity records exact. Input key
`cf68a74dd29b3f9eae6eeeff857e4588297fea17311d0d7e359ca0d79d0045d4`.
Actual hosted candidate SHA256
`c3b4efc3a5596ae1eb1a5ca88a1ab227ffb841a68ecbf5b4dd309c0643546b37`,
22,096,088 bytes vs actual local projected archive
`bcff676bb9076582524c7a6eb0f85a7a6e47784d16552b9b89e4784fc8bb3e5f`,
22,095,880 bytes. **+208** bytes; both 393 objects/394 total
members including index, 39 claimed exports. Local host OS27.2.1/26B131.
No hosted archive bytes are available here.

### Actual host vs local structural localization

- Full ordered **name** aggregate is exact. Of 13 full group SHA256
  sets, 12 exact; only index range 0–31 differs in payload size,
  ar framing, payload and metadata. In the compact diagnostic member
  tags, just indices 0 and 1 differ; the other 392 tags match.
  These are truncated localization tags, not independent exact file
  attestations inside the differing group.
- Index 0 BSD32 symbol table: payload remains 211,624 bytes, ar header
  exact, 2,505 entries, 191,572 string-table bytes, four-byte padding,
  string-table SHA exact. Ranlib table SHA changes from local
  `a2ea61ce644878f0a05a333c5f3d91d1d97819130ff7f88809ed30c8b4d5baa8`
  to hosted
  `28d786f79b5e4844cab2901b09d454e45df545ded74a5892595cc73f294950e1`;
  index payload SHA from local
  `9808afcfdce629b656a61468ceebf0e2b37f734ea0ec2106f51524897fc9c12e`
  to hosted
  `3d06376e7802b88d4733ce89372281f11e5592433bf886b73dc83ddd1caad2e4`.
  This is consistent with member-offset changes, but old report alone
  cannot prove that every changed index byte is an offset.
- Member index 1 matches the local public own-crate cgu.0 object
  (name-series SHA exact; no raw member name emitted). Local
  4,006,744 bytes vs hosted **4,006,952**; size, ar framing,
  payload and Mach-O header/load-command metadata tags differ.
  The total +208-byte archive difference is entirely the measured
  +208 member payload size; total archive framing overhead unchanged.

Per-file probe identities:
clang, ld, nm and libLTO.dylib have differing SHA256 with identical sizes;
CoreFoundation.tbd, Security.tbd, clang_runtime and libSystem.tbd exact.
Xcode/clang version-text fingerprints, SDK settings and probe headers
also match. These probe digests are outside the archive input key.

| Differing probe file label | Bytes | Hosted SHA256 | Local SHA256 |
|---|---:|---|---|
| clang | 124,520,368 | 04988adaddb282c8c074a1a55f8221452f18f64df3ca0006135f62031710377b | fc5e3cbba6ad54059295cad716aacb05ace8235f5f7a6031f1d8c15d24bd6d66 |
| ld | 2,749,968 | 40bb100edb05d0f5c2758aa74cda23355e91cd625af61f03fe8e7ec4a8e3938e | 7f7041b1bb30e5e6a815a55edf374065d5c82e1ab93f84d5b6ed5656ded24bcf |
| nm | 16,488,000 | 1fc571a76fd5ead96a062f05ee24b9fe45d79bf706de27dcca61fbe162a001d7 | 06cf29c8e3d60ab11959e6d75618d43e2c43f618b79fc56abd3749c0a43ad587 |
| libLTO.dylib | 69,194,720 | df194f1ae56889178fde3be9216b3183b7ac04654a869c446b99582c97baee0b | 153d65d2954c9b4275f8973f9bf056a9ac47f2cbe84ef99d9913b72e3ec7ed1f |

The evidence localizes the additional differing object to own crate
code generation/metadata, not broad observed std-archive changes.
It does **not** prove a particular Xcode tool, code-signing bytes,
bitcode encoding, SDK or OS build is causal. Same selected inputs
and different archive bytes remain an unresolved reproducibility
gate. No candidate can be attested based on these diagnostics.

## New narrow targeted detail

Existing #80/#82 three diagnostic record schemas and byte encoding
are unchanged. After validated full ar structure, match a unique
own-crate cgu.0 member using the pinned generated basename shape
`tinyasr-<16hex>.tinyasr.<16hex>-cgu.0.rcgu.o`. Zero or multiple
matches, unsupported or malformed object structure produce only
generic own-object UNAVAILABLE; previously valid reports still
emit. Never emit member names or raw object bytes.

The additional record `UNTRUSTED_OWN_CRATE_OBJECT_DETAIL_ONLY` is
capped at **16 KiB** (old details ≤32 KiB combined plus old input
report). Object size capped 16 MiB, up to 64 load commands, 64
sections, exactly one segment (the pinned object shape) and 100,000 symbol entries. Validate essential
ARM64 MH_OBJECT header, command bounds and supported command shapes,
segment virtual/file ranges, no duplicate load commands, unique
section-name pairs, alignment exponent and virtual range bounds,
section file offsets/lengths, relocation counts/ranges, symbol/string
table range and reference bounds, dysymtab partitions (unsupported
auxiliary tables fail), known linkedit ranges and all claimed file
span overlap. The declared segment file extent allows unclaimed
section padding, but is disjoint from relocation, symbol/string and
linkedit metadata spans. NOBITS/zerofill virtual sizes are represented with no
file contents or reloc bytes; no reading offset zero as data.
Unknown commands and corrupted/unsupported ranges fail closed.
This is bounded structure diagnostics, not complete Mach-O semantic,
symbol, relocation or executable validation.

Report only numeric structural metadata, fixed categories, full
SHA256 of member name (hashed), object/header/load commands, segment
and section descriptors, per-section content and relocation bytes,
symtab and string table, linkedit data and unclaimed-range digest.
No raw symbols, names, section contents, command options, version
values, paths or environment. Build-version/UUID commands only
reported as bounded command ID, size, digest. Instruction, data,
LLVM metadata, unwind/other metadata and zerofill categories are
heuristic fixed section classifications for comparison rather than
semantic code analysis. No executable tools, archive extraction,
new native invocation or upload. Original failed compile exception
and missing receipt preserved; success path unchanged.

## Actual existing local object baseline, read-only

Both existing local projected A/B actual archive objects produce
identical new report 10,543 characters, SHA256 + LF
`2461e444c5d8f854d54783ecd242d1cf36661e2f67365209045c8b10fbae6e75`.
Existing local trusted full-install archive has identical own-object
detail except different candidate key. Member index 1 full name SHA
`1bb098bb237780816733186da191c75063f1101bf972e455f7229a7d6e5b6a80`;
object SHA
`3631d49db568ceab41145636bcac761eb485df2d50c6e35969c93db6e8670a2b`;
4,006,744 bytes, 5 load commands, 14 sections, 20 unclaimed/padding
bytes. Reported local instruction bytes 550,172; 9 data sections
65,175 bytes; 2 LLVM metadata sections 3,104,865 bytes; 2 metadata
sections 12,952 bytes; symbol table 2,035 entries / 32,560 bytes;
string table 119,912 bytes; linkedit hint 16,800 bytes. These are
structural byte counts, not runtime measurements. No actual hosted
own-object detail exists yet.

Old projected structural report remains byte-identical SHA
`cd226b90a111e05bc528ca2719568e36b7d80eeae97d46aa7558ce4b077a7f46`.
Old local full input/probe reports remain byte-identical SHA
`db6ac749ff8bd9fb8643e4d90eb6ecc4dc3f4e01e78d793aa8b9903249daa0b1` /
`9da92bcfe40bb8456b5b84e37511afb3c129324aaad57b50591868e79c4529f0`.

Initial local synthetic guard suite **27/27** (six new test methods):
unique/duplicate/nonmatching target, valid code/data/NOBITS with no
file bytes, section/relocation/symbol/command/gap mutations, unsafe
overlapping/overflow/truncated offsets, alignment, duplicate pair/
command, malformed symbol/unsupported auxiliary table/linkedit,
bound and generic fallback, unchanged prior reports/original failure/
no receipt, no raw unsafe values. Existing archive read-only guard
tests retained. No candidate was rebuilt, linked or run.

Next existing automatic compile may provide the targeted untrusted
comparison if allocated. Do not manually dispatch or turn it into
attestation; owner decision is still required on exact reproducibility
domain, host/toolchain inputs and independently reproduced archive
evidence. No schema or release policy change.

Final local verification with network denied: CI guards 27/27, wrapper
13/13, fixture 8/8, strict trace 17/17, inert C sanitizer PASS; actual
commonTest 58/58 (no skips/aborts/failures) on clean code commit
`6aec95799824cee3f33e8a07deb97212217d06eb` with existing isolated pinned cache. Final
evidence-only commit does not change code. No new native build.

Independent review found that the original parser accepted two
distinct segments with disjoint file spans but overlapping virtual
ranges, and an enlarged declared segment extent overlapping a
relocation table. The narrowed one-segment shape and metadata-vs-
segment extent checks reject both, including enlarged extents into
later metadata. Valid section padding still works. Corrected offline
CI guard suite **28/28**; actual pre-existing A/B projected read-only
reports remain exactly 10,543 characters, SHA256 including LF
`2461e444c5d8f854d54783ecd242d1cf36661e2f67365209045c8b10fbae6e75`.
Full-install candidate remains identical except key. No rebuild or
execution, unchanged original failure/older report behavior.
