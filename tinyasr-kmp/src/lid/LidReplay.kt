package io.github.ictimon.tinyasr

import kotlinx.coroutines.*
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.channels.produce
import kotlinx.coroutines.flow.*
import io.github.ictimon.tinyasr.internal.pcm.*
import io.github.ictimon.tinyasr.internal.pcm.PcmChunk as InternalChunk

/** A single original source claim, bounded rendezvous handoff, exact real
 * prefix replay. At most one boundary suffix and one pending producer chunk;
 * the prefix sample buffer has a fixed cap irrespective of chunk partition. */
@OptIn(ExperimentalCoroutinesApi::class)
internal suspend fun <T> withLidReplay(
    input: PcmInput,
    limit: Int = LID_PREFIX_FRAMES,
    block: suspend (LidPrefix, PcmInput) -> T,
): T = coroutineScope {
    require(limit in LID_VAD_BLOCK..LID_PREFIX_FRAMES && limit % LID_VAD_BLOCK == 0)
    val chunks = input.claim()
    val channel = produce<InternalChunk>(capacity = Channel.RENDEZVOUS) {
        val guard = CollectorGuard(currentCoroutineContext().job)
        var expected = 0L
        try {
            flow {
                chunks.collect { chunk ->
                    guard.enter()
                    try {
                        guard.checkActive()
                        emit(chunk)
                        guard.checkActive()
                    } catch (failure: Throwable) { throw guard.poison(failure) }
                    finally { guard.leave() }
                }
            }.collect { chunk ->
                guard.checkActive()
                if (chunk.firstFrame != expected)
                    throw PcmFailure(PcmFailureKind.INVALID_INDEX, "noncontiguous Auto PCM source")
                send(chunk)
                expected = chunk.endFrame
                guard.checkActive()
            }
            guard.seal()
            guard.checkActive()
            guard.complete()
        } catch (failure: Throwable) { throw guard.poison(failure) }
    }
    try {
        val prefix = FloatArray(limit)
        var filled = 0
        var eof = false
        var suffix: InternalChunk? = null
        while (filled < limit) {
            currentCoroutineContext().ensureActive()
            val received = channel.receiveCatching()
            if (received.isClosed) {
                received.exceptionOrNull()?.let { throw it }
                eof = true
                break
            }
            val chunk = received.getOrThrow()
            val count = minOf(chunk.frameCount, limit - filled)
            chunk.copyInto(prefix, filled, 0, count)
            filled += count
            if (count < chunk.frameCount) {
                val rest = FloatArray(chunk.frameCount - count)
                chunk.copyInto(rest, 0, count, chunk.frameCount)
                suffix = InternalChunk.copyOf(chunk.firstFrame + count, rest)
            }
        }
        val replay = PcmInput.singleUse(chunks = flow {
            var offset = 0
            while (offset < filled) {
                currentCoroutineContext().ensureActive()
                val end = offset + minOf(MAX_PCM_CHUNK_FRAMES, filled - offset)
                emit(InternalChunk.copyOf(offset.toLong(), prefix.copyOfRange(offset, end)))
                offset = end
            }
            suffix?.let { emit(it) }
            for (chunk in channel) emit(chunk)
        })
        block(paddedPrefix(prefix, filled, eof), replay)
    } finally {
        // No fallback / no-speech / cancellation: unwind the original
        // producer, never start a second source or abandon it collecting.
        channel.cancel()
    }
}
