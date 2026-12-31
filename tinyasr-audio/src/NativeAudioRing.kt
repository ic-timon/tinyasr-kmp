package io.github.ictimon.tinyasr.audio

import kotlin.concurrent.atomics.AtomicBoolean
import kotlin.concurrent.atomics.AtomicLong
import kotlin.concurrent.atomics.AtomicReference
import kotlin.concurrent.atomics.ExperimentalAtomicApi

/** Native capture format, not the core's 16 kHz mono output format. */
internal data class NativeAudioFormat(val rate: Int, val channels: Int) {
    init {
        require(rate == 16_000 || rate == 44_100 || rate == 48_000)
        require(channels in 1..8)
    }
}

/** Internal native-rate mono ingress. A desktop C ring can replace the
 * Kotlin ring without a second queue/downmix/resampler or callback into VM.
 * Control/reader methods never run on the native realtime callback. */
internal interface MonoCaptureInput {
    val format: NativeAudioFormat
    val fault: CaptureFault?
    val isAborted: Boolean
    fun seal()
    fun abort()
    fun readInto(destination: FloatArray): Int
    fun drained(): Boolean
    suspend fun closeInput(normalDrain: Boolean) {} // in-memory ring has no native resources
}

internal enum class OfferResult { Accepted, Stopped, Aborted, InvalidPcm, Overrun }
private enum class InputState { Open, Sealed, Aborted, InvalidPcm, Overrun }

/**
 * Dedicated bounded SPSC mono input ring. Allocate once before producer starts.
 * offer() borrows the interleaved input array until return (caller must not
 * mutate it concurrently), validates and copies into unpublished ring cells.
 * The callback does not suspend, allocate a buffer/event, acquire a mutex,
 * call a Flow/Channel, log, invoke arbitrary callbacks or access a sink.
 *
 * The index denotes the first *native-rate frame*, relative to this attempt.
 * All-or-nothing admission; no frame replay, hidden gap, overwrite or drop.
 * A concurrent producer/reader is a contract fault, not an implicit MPMC queue.
 * Common sequentially consistent atomics publish cells after writing and free
 * them after reading. Native realtime/lock-free behavior remains platform
 * implementation evidence, not a Kotlin/compiler portability promise.
 */
@OptIn(ExperimentalAtomicApi::class)
internal class NativeAudioRing(
    override val format: NativeAudioFormat,
    val capacityFrames: Int,
    private val maxOfferFrames:Int=MAX_CALLBACK_FRAMES,
) : MonoCaptureInput {
    companion object {
        const val MAX_CALLBACK_FRAMES = 4096
        internal const val MAX_BOUNDED_PLATFORM_OFFER = 19200
    }
    init { require(capacityFrames in 1..262_144 && maxOfferFrames in 1..MAX_BOUNDED_PLATFORM_OFFER) }
    private val cells = FloatArray(capacityFrames)
    private val write = AtomicLong(0)
    private val read = AtomicLong(0)
    private val state = AtomicReference(InputState.Open)
    private val producing = AtomicBoolean(false)
    private val consuming = AtomicBoolean(false)

    override val fault: CaptureFault?
        get() = when (state.load()) {
            InputState.InvalidPcm -> CaptureFault.InvalidPcm
            InputState.Overrun -> CaptureFault.Overrun
            else -> null
        }

    override val isAborted: Boolean get() = state.load() == InputState.Aborted

    // Administrative observations are not one atomic snapshot. Consumers
    // use drained() and the actual read/write publication protocol.
    val publishedFrames: Long get() = write.load()
    val consumedFrames: Long get() = read.load()

    private fun result(s: InputState): OfferResult = when (s) {
        InputState.Open, InputState.Sealed -> OfferResult.Stopped
        InputState.Aborted -> OfferResult.Aborted
        InputState.InvalidPcm -> OfferResult.InvalidPcm
        InputState.Overrun -> OfferResult.Overrun
    }

    private fun fail(failure: InputState): OfferResult {
        while (true) {
            val s = state.load()
            if (s != InputState.Open && s != InputState.Sealed) return result(s)
            if (state.compareAndSet(s, failure)) return result(failure)
        }
    }

    fun offer(firstFrame: Long, interleaved: FloatArray, offset: Int, frames: Int): OfferResult {
        if (state.load() != InputState.Open) return result(state.load())
        if (!producing.compareAndSet(false, true)) {
            // An overlapping callback before sealing is not serial SPSC.
            return if (state.load() == InputState.Open) fail(InputState.InvalidPcm) else result(state.load())
        }
        try {
            // This is the admission point relative to seal(). Already-admitted
            // work can finish; after seal no new callback is accepted.
            val admitted = state.load()
            if (admitted != InputState.Open) return result(admitted)
            val start = write.load()
            if (firstFrame != start || firstFrame < 0 || frames !in 1..maxOfferFrames || offset < 0 ||
                offset > interleaved.size || frames > (interleaved.size - offset) / format.channels ||
                firstFrame > Long.MAX_VALUE - frames)
                return fail(InputState.InvalidPcm)
            val used = start - read.load()
            if (frames > capacityFrames.toLong() - used) return fail(InputState.Overrun)

            var input = offset
            var index = (start % capacityFrames).toInt()
            repeat(frames) {
                var sum = 0.0
                repeat(format.channels) {
                    val sample = interleaved[input++]
                    // Reject the whole offered block, not sanitize the source.
                    if (!sample.isFinite() || sample < -1f || sample > 1f)
                        return fail(InputState.InvalidPcm)
                    sum += sample.toDouble()
                }
                // Equal-weight normalized downmix. No overflow/clipping;
                // opposite phases cancel rather than being rectified.
                cells[index] = (sum / format.channels).toFloat()
                index++
                if (index == capacityFrames) index = 0
            }
            val finalState = state.load()
            if (finalState != InputState.Open && finalState != InputState.Sealed) return result(finalState)
            // An abort may race this publication; reader checks terminal
            // state before and after reading, so aborted data isn't delivered.
            write.store(start + frames)
            return OfferResult.Accepted
        } finally { producing.store(false) }
    }

    /** Close callback admission without waiting for the reader/collector. */
    override fun seal() { state.compareAndSet(InputState.Open, InputState.Sealed) }

    /** Sticky failure isn't overwritten by close. No new read/admission. */
    override fun abort() {
        while (true) {
            val s = state.load()
            if (s != InputState.Open && s != InputState.Sealed) return
            if (state.compareAndSet(s, InputState.Aborted)) return
        }
    }

    /** Copies at most destination.size native mono frames into worker storage. */
    override fun readInto(destination: FloatArray): Int {
        require(destination.isNotEmpty())
        if (!consuming.compareAndSet(false, true)) {
            fail(InputState.InvalidPcm)
            return 0
        }
        try {
            if (fault != null || isAborted) return 0
            val start = read.load()
            val count = minOf(destination.size.toLong(), write.load() - start).toInt()
            var index = (start % capacityFrames).toInt()
            repeat(count) { i ->
                destination[i] = cells[index]
                index++
                if (index == capacityFrames) index = 0
            }
            read.store(start + count)
            return if (fault != null || isAborted) 0 else count
        } finally { consuming.store(false) }
    }

    /** True only after no admitted producer can still publish and queue empty. */
    override fun drained(): Boolean =
        state.load() == InputState.Sealed && !producing.load() && read.load() == write.load()
}
