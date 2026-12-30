# G1-04 · Internal transport boundary

Internal seam behind the accepted task-first API, not a public SDK
interface or platform bridge. Suspend functions permit Worker
request/response as well as direct C calls. Caller-owned serialization,
cancellation, lifecycle and teardown races are G1-05.

| Operation | Internal contract |
|---|---|
| info | owned ABI, available language codes and per-language chunk hints (C chunk_ms × 16 at 16 kHz), provisional per-call push maximum, LID support; not a platform support promise |
| create | exact resolved language, file/live mode, optional beam width; distinct session object, never a raw pointer |
| push | consume or copy caller-owned FloatArray before return; bound per native call; no PCM validation/resampling/continuity pipeline yet |
| next | typed owned LiveEvents or FileUnits, AwaitingInput, Drained; no raw JSON in result |
| finish | signal normal end only, then drain all output until Drained |
| close | release owned resource without fabricating normal finish |
| detectLanguage | ordered candidates and bounded caller PCM prefix; returns Candidate(code, probability) or NoDecision, failures typed |

One owner calls a session at a time; drain until AwaitingInput before
further push, then finish and drain until Drained. No unbounded queue.
State-machine checks, parallel/cancellation semantics, actor/job
lifecycle and platform loading are not implemented.

## C ABI v10 mapping

Direct C live session push and finish each return borrowed UTF-8 JSON
event arrays valid until the next native call. Copy or parse the owned
packet before returning control; retain at most one pending live packet,
then next returns typed events. Native live NULL from an otherwise-valid
object is failure, not no-event. Lack of queued packet is adapter state
(AwaitingInput or, after normal finish, Drained). Empty array is a valid
empty packet, not EOF.

C file push/finish are void. file_next yields a borrowed JSON array of
timed units until NULL. On a valid file object NULL before finish means
AwaitingInput; after finish marks Drained. Never interpret a backend
failure/invalid pointer as normal NULL. Empty arrays are valid packets.
FileUnits preserve native order, join flags and timings across batches.
They do not use live event envelopes.

Existing strict common parser validates both wire shapes with same syntax
and timed-unit budgets. TransportDecoding maps malformed/oversized wire
payloads to typed protocol failure and native live NULL to backend failure.
Operation context can be supplied by a bridge decoding at push/finish.
Actual platform bridge remains unimplemented.

LID rc=1 yields candidate and observed probability, even below accepted
initial configurable threshold. rc=0 is NoDecision: native header allows
no speech in examined audio OR no known candidate. Not full-input
NoSpeech, AwaitingInput or Drained. Upper layers validate candidate
mapping/horizon and decide no speech only after normal EOF and full-input
confirmation. Native rc=-1 is failure. No implicit fallback, code
switching, model/network access.

## Fake and acceptance limits

Test-only ScriptedTransport consumes expected operations in order, each
create returns independent session. Snapshots pushed arrays; owned wire
events decoded by actual common parser. Kotlin standard coroutine
continuations execute deterministic immediate fakes; no production
async scheduling asserted. Its 16,000-frame push limit is fixture
capability, not frozen SDK budget. Errors classify operation/internal
reason provisionally; fine taxonomy and actual release/free tests
remain future gates. No PCM validation beyond per-call size cap.

Later one-shot file vs chunked file must compare same PCM/model/options
and file path, not live. Fake replays actual G1-01 round-2 file arrays,
4 × 17 units including post-finish tail; first file unit ends at 1.64 s
while live ended 1.60 s. Synthetic packets test cross-batch join and
empty packet distinctions.
