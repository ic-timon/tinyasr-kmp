package tinyasr.internal.pcm

import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import tinyasr.internal.lifecycle.SessionOwner
import tinyasr.internal.transport.*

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
    return owner.withSession(request) { session ->
        val block = FloatArray(CANONICAL_PUSH_FRAMES)
        var filled = 0
        var expectedFrame = 0L

        suspend fun drain(until: TransportRead) {
            while (true) {
                currentCoroutineContext().ensureActive()
                when (val read = session.next()) {
                    until -> return
                    is TransportRead.FileUnits, is TransportRead.LiveEvents -> onPacket(read)
                    else -> error("unexpected drain boundary") // ManagedSession rejects invalid phase
                }
            }
        }
        suspend fun push(count: Int) {
            // Transport consumes/copies before returning; the full buffer can
            // be immediately reused. Only a short EOF tail needs a new array.
            session.push(if (count == block.size) block else block.copyOf(count))
            drain(TransportRead.AwaitingInput)
        }

        // An upstream producer must not turn a downstream validation or
        // delivery failure into normal EOF by catching the emit exception.
        var downstreamFailure: Throwable? = null
        chunks.collect { chunk ->
            downstreamFailure?.let { throw it }
            try {
                currentCoroutineContext().ensureActive()
                // PcmChunk already validated the *entire* immutable snapshot.
                // Reject continuity before copying/submitting any of this chunk.
                if (chunk.firstFrame != expectedFrame)
                    throw PcmFailure(PcmFailureKind.INVALID_INDEX, "expected contiguous frame $expectedFrame, got ${chunk.firstFrame}")
                var offset = 0
                while (offset < chunk.frameCount) {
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
            } catch (failure: Throwable) {
                downstreamFailure = failure
                throw failure
            }
        }
        downstreamFailure?.let { throw it }
        // Normal source EOF only. No flushing in finally on error/cancel.
        currentCoroutineContext().ensureActive()
        if (filled != 0) push(filled)
        session.finish()
        drain(TransportRead.Drained)
        currentCoroutineContext().ensureActive()
        PcmIngestionResult(expectedFrame)
    }
}
