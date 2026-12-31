# G3-02 optional pinned gzip download/cache

Implementation `a55a73962b08ba0f496590045d9600b2e5fa20b0`. Actual Mac ARM64
27.2.1 (26B131), Xcode 27.2 (27B52), Rust 1.98.0, Kotlin Toolchain 0.15.0 /
Kotlin 2.5.0, existing Temurin 21.0.12+8 and provisioned Native compiler
25.0.5.1+2. Isolated existing caches, external network denied; no new asset
acquired, no actual remote request.

- Explicit ModelDownload and ModelFetcher host transport. No SDK HTTP,
  automatic URL selection, implicit network during open, or credentials
  in source identity. Bounded nonempty 64 KiB chunks copied before use.
  Standard JDK Inflater / system Native zlib DEFLATE, common strict one-member
  gzip framing, bounded optional metadata, CRC32/ISIZE and EOF; exact
  compressed/decoded byte sizes and SHA256. Original #24 exclusive
  revision transaction/ready marker remains; compressed `.part` files
  owned by new revision, removed after decode, never published or retained
  in successful cache. No overwrite/repair of existing corrupt revisions.
- Same-instance same-revision dedup with descriptor conflict detection and
  cancellation-safe lease cleanup. Different instances/processes not
  deduplicated; exclusive filesystem reservation prevents clobber.
  Existing verified local install may satisfy decoded content without
  asserting compressed provenance. Downloaded receipt checks exact pins.
  No eviction/disk budget, partial resumption, crash durability, or
  concurrent hostile-writer claim.
- Actual JVM and Native main/test builds using pinned prepared source and
  `./kotlin --shared-cache-dir=<isolated> build -m tinyasr-kmp -p jvm`
  and `-p macosArm64` under denied network. Reused existing verified
  JDK25 provision-state as in G2-07. Native linked regression executable.
  Initial compile corrected Kotlin receiver qualification. Nonfatal
  existing Native cache linker warnings.
- Final actual staged JVM JAR 1,272,641 bytes SHA256
  `ce07ce6344605d1ef187e3cab7f694974d5749f6a9ec5b76c82355dfdda67e26`.
  Native main KLIB 282,180 bytes SHA256
  `db3bcfd3d4e6a5c15059c330fcbd46fd8e833602843e18749d4d352e168b9615`;
  cinterop 7,429,180 bytes SHA256
  `7e92610a6db72ecabbdf892d742d5814498b0ca2f7464055fe778704cd9b9f6a`.
  Existing G2-07 stage helpers verified same attested MAC archive key
  `4983302686c9ab909dc575eb02e161470801a9e4c30cb56c2f4c942f1c925999`
  and SHA256 `bcff676bb9076582524c7a6eb0f85a7a6e47784d16552b9b89e4784fc8bb3e5f`;
  JVM dylib unchanged. No root publication.

## Actual source-free public consumer

[Sample and run commands](../../spikes/g3-02-download/README.md).
Independent ordinary Amper JVM and Native apps from final staged
artifacts; both printed
`PASS explicit gzip cache integrity/failures/cancel/retry/dedup/offline/public FILE/LIVE`.

The known tiny gzip for abc tested both actual decoders. Matching compressed
hashes of truncated trailer, bad CRC, trailing bytes, concatenated members
and decoded-size overflow all rejected; partial fetch, wrong compressed
hash, simulated offline exception, cancellation then retry, two same-key
concurrent callers (one fetch per role), exact no-fetch cache hit and source
receipt conflict passed. Deterministic common fake filesystem tests also
exercise disk-write failure after partial transaction, previous verified
cache byte preservation, waiting same-key retry after cancelled owner,
in-flight conflict and swallowed invalid custom Flow callback. A sequential
admission guard poisons a broken callback before any further writes/commit;
host must still honor Flow/cancellation; no unbounded queue.

Actual pinned local fetcher maps exact HF revision-qualified source IDs to
the existing G0-02 verified local compressed files only. Rechecked
34,853,528 bytes total:

| gzip | bytes | SHA256 |
| --- | ---: | --- |
| en-es-it-pt.tzf.gz | 32201841 | 7f2dcfcf16abd076769291aff538afa48ae08697c1ec69b90c7b9896f28b2e20 |
| silero_vad.onnx.gz | 1936861 | 4f4fd094f7d05a852d037c5c190c91fd2c0b87047f4f788da63ad7322e7fbc13 |
| tinypar.tpar.gz | 714826 | cc84c450dd4e4fd84932e09f1e4154cced22ce2026a2e949d26ceeca072a4d50 |

HF revision `0b8ad96c026b90e3d47e20fa2b3d7b0c87a68239`. Both installed
copies independently rehash to all decoded pins in
[G3-01 evidence](G3-01-model-store.md), identical installed manifest
SHA256 `08b43b175d7862a18409404146fb5b90305cf00910ef22c3c2d5b2b8b7007f75`,
download receipt SHA256
`f7f7a1336ee59783510378f3aff83999dfe1ec31774e24260cde8d2cf5c659b6`.
Final scratch stores contained just successful tiny and model revisions,
zero `.part` files or failed revision directories. Cache hit used a
transport that fails if invoked. Existing single English PCM fixture SHA256
`06cc04ae48489b7b21000a2c3bfb6f21d687757791824dd16a5288998aaeed3f`,
actual FILE and LIVE each 17 units. No ASR quality benchmark.

Exact committed common projection network denied
`python3 ci/validate.py common-test --work <scratch> --local-cache <isolated>`
**68/68** including four new common transaction controls. Actual Native
linked test executable **73/73**. CI Python unit **28/28**.
Source/test byte identity checked against compiled scratch, sample byte
identity checked against both consumers. Scoped #27 acceptance for
platform-neutral core/current supported Mac adapters: actual local codec
and cache, simulated transport/disk failures (not actual remote outage or
disk exhaustion), no new asset/network/download. Android/Wasm gzip/model
actuals Unsupported, other hosts unverified, host HTTP integration,
publication/device and remaining G3 gates unchanged. Provisional provider
API, no freeze.

## Independent review correction: committed origin provenance

Commit `6ff9c8d4a32676817f32147fa6e206734ad66113`. Reviewer reproduced a
downloaded tiny revision accepted as a legacy offline cache hit after only
its source receipt was removed; a changed requested source was then also
accepted without fetch. Corrected: true legacy/ordinary offline installs
retain exact base manifest and exclusive `ready`; downloaded installs
commit exclusive `ready-download` and bind exact source receipt byte count
and SHA256 into the installed manifest. Both ready kinds or an unexpected
source receipt on offline origin fail closed. Downloaded missing/altered
receipt is ModelCorrupt on ordinary open and cache lookup; intact but
different requested source is ModelRevisionMismatch. Legitimate prior
offline install still reuses verified decoded bytes without source
provenance assertion or fetch. No migration of unmerged experimental
download directories, no stronger hostile-writer claim.

Actual bounded fresh Mac JVM and Native public sample repeated PASS with
own synthetic receipt changed then removed, ordinary open plus same/changed
source rejected, genuine offline install reuse, and actual existing English
FILE/LIVE. One new deterministic common regression, **69/69 common**, actual
Native **74/74**, unchanged CI 28/28 evidence. Corrected verified JAR
1,275,921 bytes SHA256
`c1d9467c42427c0aea25d8161a3ef5faec531703bb0d09295d858839dc1dd933`;
Native main KLIB 287,240 bytes SHA256
`163f1e5111dac4336d55c2b65ab838931a9494077471cd7356272d7fc4342e38`.
Cinterop, native archive and decoded hashes unchanged. Actual corrected
download receipts on both targets retain SHA256
`f7f7a1336ee59783510378f3aff83999dfe1ec31774e24260cde8d2cf5c659b6`;
new bound installed manifest SHA256
`f6402f237793373f9037283216eee71e482b10e187bc852014911fefb3fb23e6`.
Real pack has only ready-download, offline synthetic has only ready and no
source receipt, deliberately damaged synthetic has no source receipt but
retains ready-download and is rejected. No .part residue, no new assets,
network, or other behavior changes.
