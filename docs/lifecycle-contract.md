# G1-05 · Internal serialized lifecycle

The internal SessionOwner/ManagedSession wrap G1-04 transport only.
No public facade or platform bridge is implemented. See accepted
[core contract](api-contract.md) and [transport seam](transport-contract.md).

## Session state

| State | Valid operations / transition |
|---|---|
| READY | push → RUNNING, finish → FINISHING (empty input), close |
| RUNNING | drain next until AwaitingInput, push only when previous input drained, finish → FINISHING, close |
| FINISHING | drain next; any packet still nonterminal, Drained → FINISHED; repeated finish no-op; close |
| FINISHED | repeated finish no-op, next returns Drained without native call, close |
| FAILED | no further native calls except close |
| CLOSING | admission closed immediately, in-flight native call must settle before release; repeated close awaits same result |
| CLOSED | no new native operations; repeated close returns/rethrows the same release result |

One serial mutex per session, independent session locks; separate
short admission/state mutex protects transitions. No state mutex held
during native calls. A state publication linearizes after native return
and active caller/closing checks; close can admit no new calls after
marking CLOSING, but an already-admitted call may settle. Cancellation
while waiting for serial mutex never invokes native or poisons another
operation. After a native call is admitted it runs in a non-cancellable
context to avoid abandoning an in-flight native/Worker action. If caller
cancelled or session closing before publication, no successful packet/
finish is returned; native failure/cancellation transitions FAILED
unless already closing. Actual bridge must guarantee admitted calls
eventually settle; timed native interruption/Worker abort protocol is
not implemented/tested by this layer. No forced free of a running call.

Drained before normal finish, AwaitingInput after finish or mismatched
packet type are protocol failures. EOU, empty arrays and rc0 are not
terminal ASR success. Finished is transport drain, not classification
of no speech. Reducer remains separate; a future consumer issues only
one semantic terminal after confirmed normal drain. Abort/close never
calls native finish just to clean up.

Close shields cleanup regardless of caller cancellation; leader marks
CLOSING then waits on serial lock. Exactly one native close attempt,
records CLOSED and shared result; repeated calls replay cleanup failure
rather than retry an unsafe free. Reentrant close/operation inside
a native call rejected explicitly. The inherited coroutine marker keeps
the complete immutable identity ancestry of native operations and close
callbacks: A → B is valid, A → B → A is reentrant even in descendants
and must fail before waiting on a serial mutex or release deferred. Constructor mode mismatch releases
acquired resource before typed create failure.

## Instance/lease scope

Each withSession is structured in a child coroutine scope of its caller,
registering that lease Job under a short owner mutex. Owner close marks
admission closed, cancels only instance-owned lease Jobs (not unrelated
siblings/parent jobs), awaits their settled calls and released sessions,
then invokes one internal disposal callback. No actual model cache here.
Concurrent closes share result; disposal/lease cleanup errors retained.
No owner close from within descendant of its active lease (including
nested owners) or its own disposal callback; explicit rejection prevents
deadlock. Context marker is inherited by structured children. Escaped
session object is closed by scope exit and cannot invoke native calls.

Creation is shielded and raw session assignment occurs **inside** the
shield before returning to cancellable caller; finally always releases
if acquired. Backend create that throws before returning a resource is
responsible for partial allocation cleanup. Close shielding does not
make an unrelated scope active or fake a successful recognition result.

Preserve original exception; cleanup failure is suppressed on primary,
including cancellation's original Job cause (coroutine debug recovery
may expose a wrapping CancellationException with the original in its
cause chain). Cleanup-only failure propagates. Owner close also reports
cleanup/disposal failure from cancelled active leases. Exactly-once
attempt cannot promise a faulty backend actually released its resources.

Tests use deterministic CompletableDeferred barriers and coroutine
runTest scheduling, no sleeps, models, devices or real native pointers.
They establish interleavings/ownership of internal fake call paths,
not real platform thread-affinity/native interruption safety. PCM
canonicalization, actual public task facade, model leases/cache/registry,
platform adapters and capture are separate gates.
