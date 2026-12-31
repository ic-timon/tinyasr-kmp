package io.github.ictimon.tinyasr.internal.pcm

import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.flow
import kotlin.time.Duration
import kotlin.time.Duration.Companion.nanoseconds
import kotlin.time.Duration.Companion.seconds

internal const val PCM_SAMPLE_RATE = 16_000
// Provisional internal limits, not part of the frozen public API.
internal const val MAX_PCM_CHUNK_FRAMES = 65_536
internal const val CANONICAL_PUSH_FRAMES = 1_600

internal data class PcmFormat(val sampleRate: Int = PCM_SAMPLE_RATE, val channels: Int = 1) {
    fun validate() {
        if (sampleRate != PCM_SAMPLE_RATE || channels != 1)
            throw PcmFailure(PcmFailureKind.INVALID_FORMAT, "core requires 16 kHz mono Float32")
    }
}

internal enum class PcmFailureKind { INVALID_FORMAT, INVALID_SAMPLE, INVALID_INDEX, EMPTY_CHUNK, LIMIT, CONSUMED, INVALID_FLOW }
internal class PcmFailure(val kind: PcmFailureKind, message: String) : IllegalArgumentException(message)

/** An immutable PCM snapshot, absolute sample-frame index relative to task start. */
internal class PcmChunk private constructor(val firstFrame: Long, private val samples: FloatArray) {
    val frameCount: Int get() = samples.size
    val endFrame: Long = checkedEndFrame(firstFrame, frameCount)
    fun copySamples(): FloatArray = samples.copyOf()
    internal fun copyInto(destination: FloatArray, destinationOffset: Int, startIndex: Int, endIndex: Int) {
        samples.copyInto(destination, destinationOffset, startIndex, endIndex)
    }

    companion object {
        fun copyOf(firstFrame: Long, samples: FloatArray): PcmChunk {
            if (samples.isEmpty()) throw PcmFailure(PcmFailureKind.EMPTY_CHUNK, "zero-length PCM chunk")
            if (samples.size > MAX_PCM_CHUNK_FRAMES) throw PcmFailure(PcmFailureKind.LIMIT, "PCM chunk exceeds $MAX_PCM_CHUNK_FRAMES frames")
            checkedEndFrame(firstFrame, samples.size)
            val snapshot = samples.copyOf()
            validateSamples(snapshot)
            return PcmChunk(firstFrame, snapshot)
        }
    }
}

internal fun checkedEndFrame(firstFrame: Long, frameCount: Int): Long {
    if (firstFrame < 0 || frameCount < 0 || firstFrame > Long.MAX_VALUE - frameCount)
        throw PcmFailure(PcmFailureKind.INVALID_INDEX, "invalid or overflowing sample frame index")
    return firstFrame + frameCount
}

private fun validateSamples(snapshot: FloatArray) {
    for (sample in snapshot) {
        if (!sample.isFinite() || sample < -1f || sample > 1f)
            throw PcmFailure(PcmFailureKind.INVALID_SAMPLE, "PCM sample must be finite and within [-1,1]")
    }
}

/** Input-relative time, no wall clock. Divide first to avoid overflow. */
internal fun frameTime(frame: Long): Duration {
    checkedEndFrame(frame, 0)
    return (frame / PCM_SAMPLE_RATE).seconds + ((frame % PCM_SAMPLE_RATE) * 62_500L).nanoseconds
}

/** Source-owned single-attempt guard, shared across tasks. Replayable factory
 * must actually return a fresh, independent finite flow on each invocation.
 * Do not wrap the same hot source in two independent instances.
 */
internal class PcmInput private constructor(
    val format: PcmFormat,
    val replayable: Boolean,
    private val factory: () -> Flow<PcmChunk>,
) {
    private val claimed = MutableStateFlow(false)

    internal fun claim(): Flow<PcmChunk> {
        format.validate()
        if (!replayable && !claimed.compareAndSet(expect = false, update = true))
            throw PcmFailure(PcmFailureKind.CONSUMED, "PCM source already attempted")
        return factory()
    }

    companion object {
        fun singleUse(format: PcmFormat = PcmFormat(), chunks: Flow<PcmChunk>): PcmInput =
            PcmInput(format, false) { chunks }

        fun replayable(format: PcmFormat = PcmFormat(), factory: () -> Flow<PcmChunk>): PcmInput =
            PcmInput(format, true, factory)

        /** Explicit materialized source: snapshot once, then stream bounded
         * slices for each independent task. Empty array is normal empty EOF,
         * not an emitted zero-length chunk. Long files should use a flow.
         */
        fun fromSamples(samples: FloatArray): PcmInput {
            val snapshot = samples.copyOf()
            validateSamples(snapshot)
            return replayable {
                flow {
                    var offset = 0
                    while (offset < snapshot.size) {
                        val end = offset + minOf(MAX_PCM_CHUNK_FRAMES, snapshot.size - offset)
                        // Snapshot never escapes; this factory alone owns the copy.
                        emit(PcmChunk.copyOf(offset.toLong(), snapshot.copyOfRange(offset, end)))
                        offset = end
                    }
                }
            }
        }
    }
}
