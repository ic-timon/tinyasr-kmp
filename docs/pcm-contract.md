# G1-06 · Internal PCM validation and canonical scheduling

An internal seam behind the accepted [core contract](api-contract.md),
using the existing [lifecycle](lifecycle-contract.md) and [transport](transport-contract.md).
Not a public SDK or a native recognizer. No decode/resample/mix, capture,
LID prefix/fallback, transcript aggregation, or model asset logic.

## Format, ownership and source lifetime

- 16,000 sample frames/s, mono; `FloatArray` expresses Float32. Reject
  other declared rate/channel count before native session creation.
- Caller chunks own an immutable snapshot. Reject empty or oversized
  chunks and invalid index arithmetic, then **copy before** checking
  all values for finiteness and the inclusive range [-1,1].
  Returning `copySamples` never exposes the backing array. As with any
  snapshot copying, a caller concurrently writing its source array may
  produce a mixture of samples; every submitted sample is from the
  copied, validated snapshot, not a subsequently changed caller array.
- `firstFrame` is an absolute Long sample-frame index, starts at 0 for
  each attempt, and must equal the preceding chunk's exclusive end.
  Overflow, negative, gap, overlap, duplicate/replay fail before any
  part of the offending chunk enters the canonical buffer. Previously
  admitted chunks are not rolled back. Frame indices remain exact;
  `frameTime` uses sample-relative Duration, dividing before multiplying
  to avoid integer overflow (Duration's normal representation may lose
  sub-millisecond precision at extreme durations).
- Empty *source* (normal EOF with no chunks) is valid: no push, normal
  finish and drain. Emitted zero-length *chunk* fails, as frozen by
  G1-02; never use empty chunks as terminators. Empty `fromSamples`
  is an empty source, not an empty emitted chunk.
- Single-use input owns an atomic claim shared across distinct tasks;
  second/simultaneous/later attempts, including after cancellation or
  failure, reject before create. Replayable input takes a fresh flow
  factory; independent runs receive independent leases. Explicit
  `fromSamples` snapshots the full materialized input once and emits
  bounded immutable slices for each run. Use a finite streaming source
  for long input instead. Independent wrappers around the same hot
  producer cannot be detected. The internal runner is the consumption
  entry point, not a public source factory yet.

## Canonical schedule and memory

G1-01 actual C reference used **1600 frames (100ms)** per push; on the
pinned en-repeat file [independent G1-04 review](https://github.com/ic-timon/tinyasr-kmp/pull/59#issuecomment-8218416957)
found 11 timed boundaries differed when bypassing that schedule with one
large native push. Native language-specific `chunk_ms` (en/yue 320ms,
Mandarin 640ms in observed model packs) is a streaming-model hint, not
an instruction to push exactly that much. Pinned `lib.rs` derives it
from recognizer chunk size ×20ms. Canonical scheduling deliberately
uses one fixed 1600-frame block for all currently tested languages and
file/live inputs, not the hint, and requires backend `maxPushFrames`
to support this size. It never silently shrinks the block to fit a
backend; actual bridge compatibility and performance are future gates.
This is an implementation candidate numeric limit, not new public API.

    source.emit(owned_chunk) -> validate continuity
      -> fill 1600-frame block -> push -> next until AwaitingInput
      -> suspend on delivered packet, continue only after consumer returns
    normal source EOF -> push actual nonempty short tail once (no padding)
      -> next until AwaitingInput -> finish exactly once -> next until Drained
      -> scoped release -> return totalFrames

Full block array is reused only after push returned (transport consumes
or copies it before return). At most one 65536-frame input chunk (256 KiB)
is actively consumed, one 1600-frame assembly buffer (6400 bytes) and
at EOF one short array (<6400 bytes). No queue, channel, retained PCM
history or background producer in the runner. A snapshot copy and
materialized-source temporary slice are bounded by the per-chunk limit;
`fromSamples` explicitly retains its whole immutable source array, not
an additional queued recording. Memory controlled by upstream producer
(e.g. a caller-owned buffered/hot Flow, original array) and packet sink
(e.g. deliberate packet retention) is outside the runner's queue budget.
Transport delivers one owned bounded packet at a time (existing parser
limits); no accumulating transcript in this seam. Consumer latency
backpressures source collection. A future public bounded `transcribeChunks`
output adapter still needs its own unit/byte budget.

Any validation, transport, producer or sink failure/cancellation aborts
via scoped release: no synthetic EOF flush/finish, no success return.
Even if a broken producer swallows a downstream emit exception, the
runner remembers it and cannot convert that failure to normal EOF.
Returning `PcmIngestionResult(totalFrames)` requires actual terminal
drain and successful release, not just EOU or empty packet (nor semantic
`NO_SPEECH`). Cancellation during already admitted native operation
settles via G1-05 before release. Same caller PCM/format/model/options
and same transport mode get the same native schedule regardless of
caller chunk partition. It does **not** make native FILE and LIVE
outputs equivalent or assert exact real-model timestamps across
backends: actual one-shot/chunks file comparison is later bridge gate.
EOF tail test packets are fake, not ASR accuracy evidence.
