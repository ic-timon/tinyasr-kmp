# G2-04 · macOS ARM64 Kotlin/Native transport

Actual `NativeTransport` in `src@macosArm64` uses the registered G2-01
C ABI v10 static cinterop. The four opaque C types from `cnames.structs`
are held **only in private Kotlin fields/typed child wrappers**; callers
of internal `RecognitionTransport` never receive pointers or borrowed
C memory. No public facade/model provider/cache, no JNI dependency or
additional platform loader.

- One model `Mutex` protects local model creation/metadata/LID/close and
  child count. Each child has its own `Mutex`; the model is immutable
  after initialization, so independent sessions execute separate native
  operations concurrently. Model busy close explicitly rejects before
  releasing anything; child is counted until its actual C destructor
  returns. Session gate → model gate on close only; model gate never
  acquires child gate. `SessionOwner` closes children before disposal
  and, with `ManagedSession`, owns the common structured cancellation
  and exactly-once release. Direct child close is cancellation-shielded
  and idempotent; no forced free of a running native operation. Raw
  resource ownership is internal, not a public security capability.
- `NativeTransport.open` uses explicit local model/VAD paths with optional
  TinyPar before publication; optional LID model/VAD bytes copied/pinned
  during native copied-load. Partial open releases acquired model/LID on
  failure; exact local language code checked against metadata rather than
  implicit upstream base-language substitution. Candidate order preserved;
  raw syntax and limits consistent with JNI. No provider/download,
  automatic fallback, confidence threshold or standalone LID lease
  policy here (future public task layer #28).
- Standard UTF-8 strict encode (reject embedded NUL/unpaired surrogate,
  bound size before allocation), temporary NUL-terminated C arena. C
  borrowed result copied and strictly decoded under owning lock before
  next C call. No replacing `toKString` for native JSON; native paths/error
  strings not exposed in typed diagnostics. C invalid text, native
  failure, unavailable LID, overflow/format and resource limit map to
  internal `TransportFailure` categories. Raw PCM copied before finite
  [-1,1] validation and pinned only for synchronous C call; no retained
  caller buffer. Limits (16k push, 480k LID frames, 32 MiB LID/VAD bytes,
  4096 path/candidate bytes, 128 code bytes, 4 MiB packet bytes, beam ≤64)
  provisional same as JNI; at most 4096 children per Native model.
- Native FILE next NULL interpreted through `TransportDecoding` phase;
  LIVE push/finish nullable result is backend failure, valid `[]` is an
  owned packet; retain at most one decoded pending LIVE packet. LID
  returns typed candidate/NoDecision/error, rc0 does not classify entire
  input. Shared parser, PCM canonical scheduling, model lease/session
  state and semantic completion stay common, no parallel ASR business
  implementation. Native monotonic callback uses actual Darwin clock.

No native call interruption mid-Rust is promised. Native operations run
synchronously on the caller's coroutine thread; `ManagedSession` shields
already-admitted calls and waits for settlement before free. Actual
cancellation test places a controlled barrier inside admitted managed
operation **before** calling real C push, then releases it after owner
cancellation, proving no successful result or early destructor while
admitted call settles. It is not a test of native mid-call interruption.
Standalone LID access is model-gate serialized; future public task
lease/cancellation design remains separate.

See [independent internal Native consumer](../spikes/g2-04-consumer/README.md)
and [G2-04 evidence](evidence/G2-04.md) for actual external local-only
artifact validation with test-only compiler friend-module access. Normal
public facade consumer remains #22, no stable target or publication claim.
