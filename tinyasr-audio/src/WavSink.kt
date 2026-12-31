package io.github.ictimon.tinyasr.audio

import kotlinx.coroutines.*
import kotlinx.coroutines.flow.onEach
import kotlin.math.roundToInt
import io.github.ictimon.tinyasr.PcmChunk
import io.github.ictimon.tinyasr.PcmSource
import io.github.ictimon.tinyasr.OwnedAudioInput

/**
 * Explicit host-owned staging destination only. No implicit file paths,
 * platform storage permission, network, logging or upload. Implementations
 * write into a private attempt-owned staging file/stream; partial writes
 * are allowed; commit must be a short non-suspending atomic promotion of
 * complete bytes or throw without publication. Abort disposes/quarantines
 * only the stage it owns, never deletes/overwrites an arbitrary user file.
 * Abort must be bounded settlement independent of collector progress.
 * Host adapters must move blocking I/O off their realtime producer.
 *
 * The host must enforce destination exclusivity and real filesystem
 * semantics; this common contract is executable with injected test ports.
 */
internal interface WavDestination {
    suspend fun writeAt(position: Long, bytes: ByteArray, offset: Int, count: Int): Int
    suspend fun truncate(length: Long)
    /** Flush/close/stabilize staged bytes while still cancellable. */
    suspend fun prepareCommit()
    fun commit()
    suspend fun abort()
}

/** Explicit PCM16 little-endian mono 16k RIFF/WAVE only; RF64 is not implied. */
internal class WavWriter(private val destination: WavDestination) {
    companion object {
        const val HEADER = 44
        const val SAMPLE_RATE = 16_000
        const val MAX_FRAMES = (0xffff_ffffL - 36L) / 2L
        private const val BLOCK_FRAMES = 1600

        fun dataLength(frames: Long): Long {
            require(frames in 0..MAX_FRAMES) { "RIFF PCM16 size limit" }
            return frames * 2L
        }

        fun header(frames: Long): ByteArray {
            val length = dataLength(frames)
            val bytes = ByteArray(HEADER)
            fun ascii(at: Int, value: String) {
                value.forEachIndexed { i, ch -> bytes[at+i] = ch.code.toByte() }
            }
            fun le(at: Int, value: Long, count: Int) {
                repeat(count) { i -> bytes[at+i] = (value shr (8*i)).toByte() }
            }
            ascii(0, "RIFF"); le(4, 36L + length, 4)
            ascii(8, "WAVE"); ascii(12, "fmt "); le(16, 16, 4)
            le(20, 1, 2); le(22, 1, 2) // PCM, mono
            le(24, SAMPLE_RATE.toLong(), 4); le(28, SAMPLE_RATE*2L, 4)
            le(32, 2, 2); le(34, 16, 2)
            ascii(36, "data"); le(40, length, 4)
            return bytes
        }

        /** Explicit nearest PCM16 quantization (roundToInt ties up); -1/+1 map to limits. */
        fun quantize(sample: Float): Int {
            require(sample.isFinite() && sample in -1f..1f)
            return if (sample < 0f) (sample * 32768f).roundToInt()
            else (sample * 32767f).roundToInt()
        }
    }

    private val bytes = ByteArray(BLOCK_FRAMES * 2)
    var frames: Long = 0
        private set

    private suspend fun writeFully(position: Long, data: ByteArray, count: Int) {
        var written = 0
        while (written < count) {
            currentCoroutineContext().ensureActive()
            val n = destination.writeAt(position + written, data, written, count - written)
            // Zero progress is an explicit sink failure, not a busy loop.
            check(n in 1..(count - written)) { "WAV sink invalid/zero write progress ($n)" }
            written += n
        }
        currentCoroutineContext().ensureActive()
    }

    /** Only serialized capture-consumer calls. Validate range before any write. */
    suspend fun append(chunk: PcmChunk) {
        require(chunk.firstFrame == frames && chunk.frameCount <= BLOCK_FRAMES &&
            chunk.frameCount <= MAX_FRAMES - frames) {
            "WAV discontinuity or RIFF size limit"
        }
        val samples = chunk.copySamples()
        // PcmChunk is already immutable validated core PCM. Explicit max
        // protects the worker scratch and every position in the write loop.
        var at = 0
        while (at < samples.size) {
            val count = minOf(BLOCK_FRAMES, samples.size - at)
            repeat(count) { i ->
                val value = quantize(samples[at+i])
                bytes[2*i] = value.toByte()
                bytes[2*i+1] = (value shr 8).toByte()
            }
            writeFully(HEADER + dataLength(frames + at), bytes, count*2)
            at += count
        }
        frames += chunk.frameCount
    }

    /** Stage bytes are not yet a published recording; header written last. */
    suspend fun seal() {
        writeFully(0, header(frames), HEADER)
        destination.truncate(HEADER + dataLength(frames))
        destination.prepareCommit()
        currentCoroutineContext().ensureActive()
    }
}

/**
 * Explicit recording transaction wraps a scoped capture; body must actually
 * return after normal drain. Default capture never constructs a writer.
 * Cancellation/failure before the atomic commit admission aborts the stage,
 * including sink failure mid-write or during final header/truncate.
 *
 * Commit itself is the short non-suspending host-defined atomic publication
 * point (not a suspendable write/fsync). Cancellation observed before admission
 * wins. Once an atomic commit succeeded, the valid complete file cannot be
 * retroactively rolled back by a later caller cancellation. This is a
 * separate sink result from ASR or microphone capture outcome.
 */
internal suspend fun <T> withRecordingSink(
    config: AuthorizedMicrophoneConfig,
    destination: WavDestination,
    block: suspend (Microphone) -> T,
): T {
    var committed = false
    var primary: Throwable? = null
    try {
        val owner = currentCoroutineContext().job
        owner.ensureActive()
        val writer = WavWriter(destination)
        var deliveredFrames: Long? = null
        val result = withMicrophone(config) { mic ->
            val recording = object : Microphone by mic, OwnedAudioInput {
                override val source = PcmSource.singleUse(mic.chunks.onEach { writer.append(it) })
                override val chunks = source.chunks
            }
            val value = block(recording)
            deliveredFrames = (mic.state.value.outcome as? CaptureOutcome.Delivered)?.frames
            value
        }
        check(deliveredFrames == writer.frames) { "WAV differs from delivered PCM length" }
        owner.ensureActive()
        writer.seal()
        owner.ensureActive()
        destination.commit()
        committed = true
        return result
    } catch (failure: Throwable) {
        primary = failure
        throw failure
    } finally {
        if (!committed) withContext(NonCancellable) {
            try { destination.abort() }
            catch (cleanup: Throwable) {
                if (primary != null) {
                    if (primary !== cleanup && primary.suppressedExceptions.none { it === cleanup })
                        primary.addSuppressed(cleanup)
                } else throw cleanup
            }
        }
    }
}
