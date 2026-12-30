# G0-03 follow-up: approved packaging adapters and real consumption

2026-12-30, macOS 27.2.1 arm64. Related #3; previous
[evidence / direct-path failure](G0-03.md) remains unchanged.
[Timon approved architecture decision](../adr/0001-amper-packaging-adapters.md):
keep Kotlin Toolchain 0.15.0/Amper, narrow AAR pre-publication relocation,
same-version explicit Web assets. This spike is not a production SDK build.

## Results and limits

| Gate | Actual observation |
|---|---|
| Android AAR | PASS for declared fixture coordinate, exact root entries, deterministic relocation, both ELF64 ET_DYN machine and all 16KiB PT_LOAD alignments; both AAR file references/metadata hashes updated; original POM and root metadata unchanged |
| Android independent consumption | PASS, AGP 9.2.1 with Gradle 9.8.0/JDK 21.0.12, compile SDK 36; clean assembleDebug against final assembled root coordinate, 35 tasks executed; no library project or Rust compiler dependency |
| APK | PASS, both native binaries uncompressed, correct ELF machines / all PT_LOAD 16384, zipalign -c -P 16 verification successful |
| Device | PASS for disposable headless arm64-v8a Android 36 emulator with 16,384-byte page size; actual install + Activity calls JNI through Kotlin, logcat "JNI returned 42". No existing AVD/personal app touched. x86_64 device execution not tested |
| Web assets | PASS, same-version published local JAR selected/extracted, two declared hashes, isolated Chrome 159 headless HTTP Worker fetched JS and Wasm, returned 42. Not a KLIB injection or general bundler test |
| Assembly | PASS for simulated five disjoint roles using two real clean macOS builds; 29 files and 116 checksum files verified, deterministic rerun byte-identical; duplicate authoritative role and mismatched version rejected. Real Windows/Linux/other host outputs, partial-host root/leaf production and OS/arch-specific desktop runtime assembly not yet tested |
| Kotlin Toolchain JVM/Native and independent Gradle JVM | PASS, final assembled repo, all three returned 42; Native linker reports pre-existing cache warnings, no error |

**Gate verdict:** host-local packaging/consumer validation passes; #3 remains
open for real cross-host integration and final gate scope approval. No real
ASR inference, microphone/device recording, x86_64 Android runtime, general
Web bundler, production signature or external Maven publication. Existing
direct paths are still broken; adapter explicitly compensates for them.

## Actual producer inputs and adapter output

Prior PR #52 already produced two clean fixture publications, verified
independently, not byte-identical (see original evidence and artifact list).
This follow-up used both actual outputs, not fabricated cross-host builds:
stage each publication into five isolated role directories; select common,
macos-arm64 and web role from first; android and desktop-macos-arm64 from
second. The adapter restricts exact known fixture coordinate and filenames,
rejects signed/encrypted/unsafe/duplicate members, validates original
metadata/POM and checksum sidecars if present, moves exactly the two required
ABI entries, and emits canonical slice file SHA-256 manifest. The stage
declares source native hashes from validated fixture payload (not a separate
signed build attestation). A future production stage must ingest independently
attested compiler output hashes for real targets, not infer them from a JAR.

Final Android AAR SHA-256:
af9df62105b15ebcc1e7aec4b050bd74f5b77dbcfc74fa1ba04c854fd11c0905.
Final .module:
1459018bb722d4b9a1a3f0fc77663270c23ca3b896427e1da27df86770b4b9f8.
Unchanged Android POM:
0effa0465fd23787e77d9a2e922ca4d4a43297718d292131f8603ef76bf88743.

| Input payload | Bytes | SHA-256 |
|---|---:|---|
| jni/arm64-v8a/libg0stub.so | 5464 | 0e04b24f2220204b5af40fb93efc1e407815803fa399ccdf4dc908199fa4e3e4 |
| jni/x86_64/libg0stub.so | 5064 | 4a025a0b339744bde699109132beecb60f2ef9fbebf650b6644d5740b56fa62a |
| published Web JAR | see original artifacts | f4c045226af2dbb9f4036737e4fb817966285e8284667e5515fc8b7901829a83 |
| extracted worker.js | | 52606dbf6551742d6950c966ac830a208e2a911c1e9fb1d3494792d4f71a99ce |
| extracted g0stub.wasm | | 3bfb04ab378175ed2aee32d84d2f0c76350daabbe1adb527984d2e59cd69dbe4 |
| final debug APK (signed by AGP for fixture run only) | | bb2c91c492bff96332478ac418b29d6501f38deab15caebed53e3ab1121b1a2b |

Gradle surfaced a real negative result: alphabetically sorted .module JSON
put component first and failed resolution ("formatVersion value should be
the first value"). Preserving formatVersion first repaired it. Fresh
consumer directory with warmed dependency cache built offline in 6s.
First cold offline Gradle run lacked kotlin-reflect 2.4.10; normal isolated
dependency resolution fetched it then succeeded, not a library failure.

## Reproduce

Commands and minimum prerequisites in [fixture README](../../spikes/g0-03/README.md).
The emulator used installed Android SDK image
system-images;android-36.1;google_apis_playstore_ps16k;arm64-v8a,
Android Emulator 37.1.11.0. It was created with separate temporary
ANDROID_AVD_HOME and ANDROID_USER_HOME, launched without snapshot/audio/window
on port 5580, ADB server 5038. Restricted initial emulator launch exited 132;
isolated launch with hypervisor access allowed and software graphics booted
successfully, then was stopped after testing.

Actual negative tests: five Python tests, including strict ZIP path/collision
rules, unexpected/missing JNI and signed input, wrong ELF machine and below
16KiB alignment even with matching input hashes, missing role/version and
determinism. Against actual publication slices: duplicate common producer
(first + second) rejected with "duplicate producer role: common"; modified
Web slice version 0.0.2 rejected with "slice version/owner mismatch", no
assembly destination produced. Repeat assembly from same slices matched
all 145 files by bytes. Final root/leaf metadata verification checked
seven module/POM pairs and four distinct redirects. No signed input accepted;
final signing/upload not implemented.

## Review regression: complete graph, not only existing links

Independent reviewer reproduced a fail-open case: removing both Android
root available-at variants **before** staging preserved hashes of all
remaining referenced artifacts and incorrectly produced a success marker.
The verifier now independently declares the exact fixture graph (root
eight variants including separate Android/JVM/Wasm API and runtime links,
macOS Native API, common metadata; exact leaf variants and component
backlinks; exact variant attributes/dependencies and file names/URLs;
all POM identity/packaging fields). Duplicate JSON keys and invalid Gradle
format order are rejected. It no longer infers a graph from whatever links
are present. The same verification runs on input at stage and final assembly
before writing SHA256SUMS.

Actual two producer repositories were tested with:

    python3 test_publication_graph.py "$first" "$second" "$adapt/graph-regression"

Eight corruptions (one/both Android redirects missing, valid-but-incorrect
JVM redirect target, swapped usage attribute, missing/incorrect leaf
file reference, missing leaf variant, wrong leaf backlink) each rejected
before stage marker and separately at merge, including when a modified
slice manifest correctly hashes its corrupt metadata. All 16 regressions
passed. Two fresh real assemblies had all 145 listed checksums valid and
146 files including SHA256SUMS identical; they matched the previous
successfully consumed final repository byte-for-byte.

Fresh independent AGP against corrected graph final-a built all 35 tasks
in 8s, same debug APK SHA-256 bb2c91c492bff96332478ac418b29d6501f38deab15caebed53e3ab1121b1a2b.
Both ABI entries present and zipalign -P 16 again passed. Disposable arm64
emulator confirmed page size 16384 and logged JNI returned 42 at 15:28:21;
emulator stopped. Corrected Web extraction and browser Worker returned 42
again.

### Review regression: strict manifests and atomic final assembly

The reviewer also reproduced ambiguous producer manifests: duplicate role
or file-digest keys silently overrode earlier values. Slice parsing now
rejects duplicate keys at every JSON object level; validates exact schema,
types, role/version, full expected per-role paths, lowercase SHA-256
digests and role-specific report shapes. The Android metadata re-reader,
original AAR proof, and extracted Web manifest reader share duplicate-key
rejection; the latter also checks the exact coordinate/version/digest map.

Merge builds only in a newly created same-parent temporary directory,
verifies complete graph and checksums, generates SHA256SUMS, then publishes
the whole directory with an exclusive atomic rename. Any validation failure
removes only this invocation's temporary directory and leaves the requested
destination absent; pre-existing destinations are rejected. macOS uses
renamex_np RENAME_EXCL, actually tested; Linux renameat2 RENAME_NOREPLACE
and Windows no-replace rename branches are not host-tested (unsupported
API/filesystem must fail closed).

Re-running the actual publication regression: original 16 negatives plus
11 malformed manifest cases (including duplicate role, duplicate file key,
nested duplicate, unknown root key/path, wrong field types and malformed
digest) all rejected with no requested destination or abandoned staging.
Existing nonempty destination preserved; direct exclusive rename into
an existing empty destination rejected without replacing it. Two positive
assemblies again produced 146 identical files including the success
marker, byte-identical to the earlier Android/JVM/Native/Worker-consumed
repository. Five adapter unit tests passed, original candidate proof
passed, and explicit Web extraction matched previous files byte-for-byte
with a new actual Chrome Worker returning 42.
