# G1-02 · Accepted task-oriented Kotlin core contract

**Accepted core contract.** On 2026-12-30 at 18:25 (UTC+08), Timon
explicitly selected “认可，冻结核心契约（推荐）” after reviewing the
refined proposal. This records the owner decision against reviewed
commit 0b8c5e6033abb067daf73cc5df991199e0372f82. The separately compiled
spike in [spikes/g1-02](../spikes/g1-02/README.md) is not an SDK or a
recognizer; public facade and source factories deliberately fail if called.
No production module imports the proposal. Source declarations are
[Contract.kt](../spikes/g1-02/contract/src/Contract.kt) and real compiled
consumer call sites [Usage.kt](../spikes/g1-02/consumer/src/Usage.kt).

## Four caller shapes

### One shot
```kotlin
val result = withTinyAsr(config) { asr ->
    asr.transcribe(PcmSource.fromSamples(pcm), Language.MandarinSimplified)
}
println(result.text)
```
The caller supplies PCM and an explicit local model configuration; no
engine/model/session tree, native handle, network or microphone required.

### UI-ready stream

```kotlin
withTinyAsr(config) { asr ->
    asr.recognize(input, Language.auto()).collect { update ->
        render(update.text)
    }
}
```

In Compose/ViewModel, collect in the owning coroutine and replace UI state
with each update, including previously confirmed text; cancel the owning
job to abort. `render` is the host callback, not a dependency on Compose.
A UI can also render confirmed/draft independently and observe typed
EndOfUtterance. Do not append update.text to the previous state.

### Long-lived instance

```kotlin
val asr = openTinyAsr(config)
try {
    asr.prewarm(LanguageCode("zh-Hans"))
    // Multiple tasks share the underlying model cache, never a session.
    val results = coroutineScope {
        listOf(
            async { asr.transcribe(PcmSource.fromSamples(a), zh) },
            async { asr.transcribe(PcmSource.fromSamples(b), zh) }
        ).awaitAll()
    }
} finally {
    asr.close()
}
```

### Optional microphone seam
```kotlin
// Host has already obtained permission; authorizedConfig is a G8 proposal seam.
withMicrophone(authorizedConfig) { mic ->
    withTinyAsr(config) { asr ->
        asr.recognize(mic, Language.auto()).collect { render(it.text) }
    }
}
```

The Stop button invokes `mic.stop()`; it stops the producer and schedules
draining its captured buffer, without waiting on the same recognition
collector to finish (which would deadlock). Normal source EOF is observed
after buffered chunks are delivered, then recognition finishes/drains. Cancel cancels the owner and closes,
without reporting success. CaptureInput is a contract seam, not an actual
microphone product. It belongs in optional audio integration in G8;
core consumes AudioInput and does not depend on it. The compiled spike
also has long file streaming and exhaustive language-only decision examples.

## Public surface and invariants

| Task | Entry / result |
|---|---|
| scoped use | suspend withTinyAsr(config) { ... } |
| long-lived use | suspend openTinyAsr(config), suspend close() |
| file | suspend transcribe(PcmSource, Language, options): Transcript |
| bounded file | transcribeChunks(...): Flow&lt;TranscriptChunk&gt; |
| streaming | recognize(AudioInput, Language, options): Flow&lt;RecognitionUpdate&gt; |
| separate LID | suspend detectLanguage(PcmSource, options): LanguageDetection |
| optional cache | suspend prewarm(LanguageCode), capabilities |

No session handles, worker handles, raw C JSON, platform pointers, or
low-level push/finish in the common API. ModelAsset(id, location) is an
opaque local catalog reference **placeholder, not included in this freeze**; details of cross-platform asset
providers, download/checksum policies, cache budgets and feature flags
are resolved in later model gates. No implicit network, model download,
or native capability fallbacks. AsrCapabilities lists available languages
and actual streaming/LID availability/upstream ABI; unavailable features
fail typed Unsupported. ModelCacheBytes (optional) is a policy candidate,
not a guarantee before G3 measurements.

### One PCM vocabulary and bounded delivery

- PcmFormat is fixed at 16kHz, mono Float32 for core; actual array type
  expresses Float32. Reject other declared format, nonfinite/outside [-1,1],
  zero-length chunks or noncontiguous/overflowing indices before native work.
  Decoding/resampling/mixing belong to the application/optional audio layer.
- PcmChunk(firstFrame, frameCount, copySamples) indexes absolute **sample
  frames**, from zero for each task, independent of wall-clock time.
  Because mono, one frame is one Float32 sample. Caller gets immutable
  ownership semantics: copyOf copies the supplied array first and then validates that same
  snapshot, copySamples returns a copy, never exposes borrowed native or mutable buffer. Chunk
  sizes may vary; bounded native sub-slicing and flow buffer budget are
  implementation gate G1-03/04. No drop, gap or silent repair.
- AudioInput exposes format/chunks. PcmSource extends it for files with
  replayable flag and explicit factories: fromSamples snapshots once,
  singleUse adapts already-owned flow, replayable accepts a fresh flow
  factory. No duplicate PcmFrame or pcmFlow names.
- PcmSource is a finite input, AudioInput may be live. Collection of
  plain AudioInput or singleUse source is single-attempt: the source
  instance owns the consumption guard across distinct tasks as well as
  simultaneous/later collection (including after cancellation). Two
  independent wrappers around the same hot Flow cannot be detected
  by the SDK; caller must not do that. The provisional G8 integration SPI
  `OwnedAudioInput` returns one stable SDK-factory single-use PcmSource for
  the entire capture attempt, shared by direct PCM and recognition; arbitrary
  AudioInput implementations without an SDK-owned source remain unsupported
  rather than silently bypassing pre-native admission. This is not an API
  freeze or a new hardware authorization route. For replayable source each collection creates a
  new session, uses independent input and lease; multiple collection of
  the same Flow only works if the source truly is replayable. The
  implementation must guard this before starting native work.
- File transcribe materializes the entire output (explicit choice); long
  file transcribeChunks emits bounded nonempty Text chunks containing
  ordered, append-only final units; joinPrevious spans chunk boundaries
  and is not reset. A successful collection emits exactly one Completed terminal record (including no speech). No entire PCM or
  full transcript retained by the chunk path. Backpressure suspends input;
  implementation must declare/test maximum queued input/output bytes and
  handle an oversized single native timed unit with a typed resource
  failure, not silently split a semantically indivisible unit. An
  oversized PCM chunk must be rejected or boundedly sub-sliced before
  queued/native use; no unbounded queue or implicit accumulation.

### Recognition state and timing

G1-01 observed real partial, commit, eou and a long-input TinyPar replace.
Confirmed is therefore editable, not append-only. RecognitionUpdate
contains read-only confirmed/draft snapshots, revision, text, selected
language/detection, optional EOU notification and completion status. End-of-utterance notifications are an ordered
list on each update; no merging, conflation or loss of multiple events.
Revision strictly increases per emitted snapshot, including terminal
update. Replace updates prior confirmed as a whole semantic snapshot;
draft is invalidated/updated as appropriate. UI replaces snapshot and
can render text lazily. Implementation must use structural sharing or
incremental/lazy storage, not eager full list/string duplication on every
partial. Consumer retaining previous snapshots intentionally retains
them; the full confirmed history is inherently O(n) in utterance length
even with shared structure. No constant-memory live-history promise;
bounded file chunks are a separate facility. Bound the queued updates
and never mutate older snapshots; performance contract tested later.

TimedText is an upstream **timed unit** not promised word/char: G1-01
Mandarin had joined chars and English words, but Cantonese returned an
entire sentence as one timed unit. Start/end are Kotlin Duration relative
to frame zero, nonnegative, start <= end, no wall-clock conversion.
joinPrevious is the upstream join flag; render without a space when true,
otherwise insert one separating space; explicit whitespace/newlines from
TinyPar must be preserved. No fabricated subdivisions or precision.
EndOfUtterance at/probability is a notification, not session completion;
native may emit none. A successful terminal update occurs after normal
finish/drain exactly once (including no speech); failure/cancel never
fabricates terminal success.

### Language selection is visible

Language.exact("zh-Hans") takes one nonblank, non-comma model code;
Language.MandarinSimplified, MandarinTraditional, English and Cantonese
are conveniences. Invalid/nonlocal not silently rerouted. Language.auto()
is the simple Auto entry; advanced detector options contain ordered
candidates and minimum confidence, Auto separately owns optional explicit
fallback. Empty candidates means locally available model codes sorted
deterministically by code (canonical case, lexicographic order);
for Chinese variants this prefers zh-Hans before zh-Hant if both exist.
An explicit list order overrides the default. Upstream returns the first
same-sounding script variant in the list; do not discard ordering. Model language
mapping comes from pinned metadata and runtime capability, not file
name guesses. No code switching mid-session.

LanguageDetection is Detected(code, confidence, examinedFrames),
Uncertain(reason, bestCandidate?, confidence?, examinedFrames), or
NoSpeech(examinedFrames). The input-relative examinedFrames count makes
the bounded detection horizon visible. G1-01 LID within the tested
candidate list: zh .962, en .878, yue .295; silence rc=0. These are
candidate-conditional probabilities, not calibrated certainty. The accepted initial configurable minimum confidence is 0.5.
It is conservative, not an empirically validated universal threshold.

Low confidence is Uncertain, not silently English. A native rc=0 on a
bounded prefix only indicates no speech in that prefix or no supported
candidate, **not** no speech for the full input. Validate candidates
against supported LID classes first; if candidate mapping fails, report
Uncertain(NO_SUPPORTED_CANDIDATE). If the prefix horizon/budget is reached
before EOF without speech, report Uncertain(PREFIX_INCONCLUSIVE); no
Completed(NO_SPEECH). NoSpeech is permitted only on normal EOF and
confirmed absence of speech in the entire input after detection/actual
processing. For a longer finite input where the bounded detector cannot
assess the entire input, use Inconclusive (the PREFIX_INCONCLUSIVE
reason), not NoSpeech. The standalone detector never accepts/ignores a
fallback parameter.

With Auto and no explicit fallback, recognition fails typed
LanguageUncertain carrying the decision; explicit available fallback may
continue, selected language reports fallback, detection stays Uncertain.
NoSpeech distinct, empty transcript/Completed(NO_SPEECH), language may
be null. With fallback, only actual normal EOF/full-input no speech
establishes terminal NO_SPEECH. No code switching mid-session.

Auto buffers a bounded prefix and replays that same prefix once before
feeding subsequent frames, including on fallback. Neither detection nor
recognition may consume a one-shot source twice or drop frames. Exact
detection horizon and fallback/threshold tests are later contracts;
standalone detectLanguage consumes its source, so later transcription
needs a replayable/new source.

### Resource scope and cancellation

withTinyAsr opens, runs block, and closes in finally even on failure.
Collect returned flows inside block; a flow escaping the block cannot
keep native resources alive and collection fails Closed. Flow is cold
in resource allocation, not an excuse to replay single-use data.
Long-lived instance leases cached model per task; concurrent independent
sessions share immutable model only when backend supports it, never native
session/file/worker. Coalesce model load; active leases block eviction.
No calls into freed handle. Close is idempotent, rejects new tasks,
requests cancellation of active instance-owned tasks, stops accepting input and
waits for in-flight native calls and lease release before disposing cache.
It does not cancel unrelated caller siblings. close internally shields
cleanup in a non-cancellable scope, so ordinary finally { asr.close() }
is sufficient.
Do not call close from inside that same instance's collecting task;
explicitly reject self-close rather than deadlock (including from the
same collecting task). CancellationException
propagates unchanged; cleanup failure attaches to original failure rather
than overwriting it. A scoped or long-lived shutdown does not fake finish.
Normal producer EOF / capture.stop drains; cancel/abort releases safely.

AsrException subclasses distinguish Closed/InputConsumed, InvalidInput,
ModelUnavailable, Unsupported, Protocol and LanguageUncertain; stable
error codes for model corruption/load vs missing, IO/cache/network and
resource budget are refined with G1-03 onward rather than leaking C error
strings or platform exceptions. No network permission by this API today.

## Owner-approved scope and remaining provisional details

Timon approved the recommended core contract on 2026-12-30 at 18:25
(UTC+08), including:

1. Task-first facade and scoped/long-lived lifecycle shape: four tasks,
   optional prewarm/close, no caller-owned Model/Session/Worker tree.
2. Recognition semantics: revisable confirmed snapshots, TimedText as
   actual timed units, explicit join, ordered EOU, terminal completion,
   and single-use/replayable PCM input contracts. Bounded file delivery
   differs from live historical snapshots.
3. Auto policy: ordered candidates, deterministic script preference,
   distinct typed uncertainty and full-input no-speech, no implicit
   language substitution, fallback only when explicitly configured.
   The accepted initial configurable minimum-confidence default is 0.5;
   it is not an empirically validated universal or permanent threshold.
   Future tuning requires evidence and review; exact detection horizon
   remains provisional.
4. Independent capture seam: AudioInput, normal stop/drain versus
   cancel/close. Concrete microphone authorization and platform permission
   APIs remain provisional until G8.

**Not frozen:** ModelAsset(id, location), concrete model provider/config
and cache-budget strategy, fine-grained error subtypes, numeric limits
and exact detection horizon, empirical threshold tuning beyond the accepted
initial configurable 0.5 default, and concrete microphone authorization.
These remain later design/verification gates. Acceptance freezes the
core caller shape and semantics, not a shipped SDK or tested production
implementation. The compiled spike is historical proposal evidence;
its facade intentionally fails if invoked. Dependent implementation
still needs its own gate acceptance and tests, with changes to accepted
core behavior requiring review.
