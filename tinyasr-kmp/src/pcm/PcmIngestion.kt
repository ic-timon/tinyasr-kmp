package io.github.ictimon.tinyasr.internal.pcm

import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.Job
import kotlinx.coroutines.job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.flow
import io.github.ictimon.tinyasr.internal.lifecycle.SessionOwner
import io.github.ictimon.tinyasr.internal.transport.*

/** Only returned after normal EOF, finish, complete transport drain and
 * successful scoped release. Not a semantic recognition/no-speech result.
 */
internal data class PcmIngestionResult(val totalFrames: Long)

/** Single-task PCM runner. No queues or independent input producer: each
 * emit suspends through push, all pending next reads and packet delivery.
 * The supplied capability snapshot is for the owner/request's backend.
 */
internal suspend fun ingestPcm(
    owner: SessionOwner,
    request: TransportRequest,
    info: TransportInfo,
    input: PcmInput,
    onPacket: suspend (TransportRead) -> Unit,
): PcmIngestionResult {
    currentCoroutineContext().ensureActive()
    val chunks = input.claim() // must precede native create
    // Same canonical schedule for every caller partition; do not tune it
    // from the model's streaming hint or silently clamp it to a backend cap.
    if (info.maxPushFrames < CANONICAL_PUSH_FRAMES)
        throw PcmFailure(PcmFailureKind.LIMIT, "backend cannot accept canonical PCM block")
    val (result, collectorGuard) = owner.withSession(request) { session ->
        val guard = CollectorGuard(currentCoroutineContext().job)
        val block = FloatArray(CANONICAL_PUSH_FRAMES)
        var filled = 0
        var expectedFrame = 0L

        suspend fun drain(until: TransportRead) {
            while (true) {
                guard.checkActive()
                val read = session.next()
                guard.checkActive()
                when (read) {
                    until -> return
                    is TransportRead.FileUnits, is TransportRead.LiveEvents -> onPacket(read)
                    else -> error("unexpected drain boundary") // ManagedSession rejects invalid phase
                }
            }
        }
        suspend fun push(count: Int) {
            // Transport consumes/copies before returning; the full buffer can
            // be immediately reused. Only a short EOF tail needs a new array.
            guard.checkActive()
            session.push(if (count == block.size) block else block.copyOf(count))
            drain(TransportRead.AwaitingInput)
        }

        // Wrap arbitrary Flow implementations in the library's SafeCollector.
        // It validates the original collection context, recognizing legal
        // structured scopes and channelFlow/flowOn downstream delivery.
        // The atomic admission guard precedes SafeCollector/accumulator use:
        // a broken concurrent emitter cannot race either mutable object.
        try {
            flow {
                chunks.collect { chunk ->
                    guard.enter()
                    try {
                        guard.checkActive()
                        emit(chunk)
                        guard.checkActive()
                    } catch (failure: Throwable) {
                        throw guard.poison(failure)
                    } finally {
                        guard.leave()
                    }
                }
            }.collect { chunk ->
                guard.checkActive()
                // PcmChunk already validated the *entire* immutable snapshot.
                // Reject continuity before copying/submitting any of this chunk.
                if (chunk.firstFrame != expectedFrame)
                    throw PcmFailure(PcmFailureKind.INVALID_INDEX, "expected contiguous frame $expectedFrame, got ${chunk.firstFrame}")
                var offset = 0
                while (offset < chunk.frameCount) {
                    guard.checkActive()
                    val count = minOf(block.size - filled, chunk.frameCount - offset)
                    chunk.copyInto(block, filled, offset, offset + count)
                    filled += count
                    offset += count
                    if (filled == block.size) {
                        push(filled)
                        filled = 0
                    }
                }
                expectedFrame = chunk.endFrame
            }
            guard.seal()
        } catch (failure: Throwable) {
            throw guard.poison(failure)
        }
        // Normal source EOF only. No flushing in finally on error/cancel.
        guard.checkActive()
        if (filled != 0) push(filled)
        guard.checkActive()
        session.finish()
        drain(TransportRead.Drained)
        guard.checkActive()
        PcmIngestionResult(expectedFrame) to guard
    }
    // A leaked custom collector must not turn an emission during scoped
    // release into an apparently successful result. Linearize terminal
    // success only after the lease has released normally.
    currentCoroutineContext().ensureActive()
    collectorGuard.complete()
    return result
}

/** Atomic non-waiting emission admission and first failure latch. Atomic
 * transitions also publish accumulator mutations between sequential emits.
 * A check immediately before each native operation is its logical admission
 * point; if violation happens afterwards, that admitted call may settle,
 * but no subsequent native operation or successful EOF can be admitted.
 */
internal class CollectorGuard(private val collectorJob: Job) {
    private sealed interface State {
        data object Idle : State
        data object Emitting : State
        data object Sealed : State
        data object Completed : State
        class Failed(val cause: Throwable) : State
    }
    private val state = MutableStateFlow<State>(State.Idle)

    fun poison(cause: Throwable): Throwable {
        while (true) {
            val before = state.value
            if (before is State.Failed) return before.cause
            if (before == State.Completed) return cause
            if (state.compareAndSet(before, State.Failed(cause))) return cause
        }
    }

    fun enter() {
        while (true) {
            when (val before = state.value) {
                State.Idle -> if (state.compareAndSet(before, State.Emitting)) return
                State.Emitting -> throw poison(PcmFailure(PcmFailureKind.INVALID_FLOW, "concurrent or reentrant PCM emission"))
                State.Sealed -> throw poison(PcmFailure(PcmFailureKind.INVALID_FLOW, "PCM emission after collection ended"))
                State.Completed -> throw PcmFailure(PcmFailureKind.INVALID_FLOW, "PCM emission after task completed")
                is State.Failed -> throw before.cause
            }
        }
    }

    fun leave() {
        // Never clear a concurrent or downstream failure.
        state.compareAndSet(State.Emitting, State.Idle)
    }

    fun seal() {
        while (true) {
            when (val before = state.value) {
                State.Idle -> if (state.compareAndSet(before, State.Sealed)) return
                State.Emitting -> throw poison(PcmFailure(PcmFailureKind.INVALID_FLOW, "PCM collection ended during emission"))
                State.Sealed, State.Completed -> error("PCM collector already sealed")
                is State.Failed -> throw before.cause
            }
        }
    }

    fun complete() {
        while (true) {
            when (val before = state.value) {
                State.Sealed -> if (state.compareAndSet(before, State.Completed)) return
                is State.Failed -> throw before.cause
                else -> error("PCM collector not sealed")
            }
        }
    }

    suspend fun checkActive() {
        // Captured job belongs to the scoped session lease. Checking only
        // the emitter's current job would permit malicious replacement Jobs
        // (including NonCancellable) to admit more work after owner.close.
        collectorJob.ensureActive()
        currentCoroutineContext().ensureActive()
        (state.value as? State.Failed)?.let { throw it.cause }
    }
}
