package io.github.ictimon.tinyasr.audio

import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.sin

/**
 * Fixed streaming centered polyphase windowed-sinc lowpass for the first
 * supported hardware rates. 129 taps, Blackman window, 7 kHz cutoff,
 * per-phase DC unity; 16 kHz is exact passthrough. Future sample look-ahead
 * is bounded to 64 native-rate frames. Outside actual file edges use zeros,
 * never emit output time beyond actual source length. A rational integer
 * phase keeps the same output sample indices across any input partition.
 *
 * Valid FIR ringing may exceed full scale. Saturate finite output explicitly
 * to [-1,1], count those samples; invalid/nonfinite input is never clamped.
 * This is an internal engineering choice, not frozen platform DSP ABI.
 */
internal class RationalResampler(private val inputRate: Int) {
    companion object {
        const val OUTPUT_RATE = 16_000
        const val RADIUS = 64
        private const val TAPS = 2 * RADIUS + 1
        private const val CUTOFF = 7_000.0
        private fun gcd(a: Int, b: Int): Int {
            var x = a
            var y = b
            while (y != 0) { val t = x % y; x = y; y = t }
            return x
        }

        /** Count output instants n/16000 strictly inside native duration. */
        fun expectedFrames(inputFrames: Long, rate: Int): Long {
            require(inputFrames >= 0 && rate in listOf(16_000, 44_100, 48_000))
            return (inputFrames / rate) * OUTPUT_RATE +
                ((inputFrames % rate) * OUTPUT_RATE + rate - 1) / rate
        }
    }

    init { require(inputRate == 16_000 || inputRate == 44_100 || inputRate == 48_000) }
    private val passthrough = inputRate == OUTPUT_RATE
    private val divisor = gcd(inputRate, OUTPUT_RATE)
    private val phases = OUTPUT_RATE / divisor
    private val step = inputRate / divisor
    private val history = FloatArray(TAPS)
    private val coefficients = if (passthrough) emptyArray() else Array(phases) { p ->
        val frac = p.toDouble() / phases
        val cutoff = CUTOFF / inputRate
        val taps = DoubleArray(TAPS) { i ->
            val x = i - RADIUS - frac
            val phase = 2 * PI * cutoff * x
            val sinc = if (abs(x) < 1e-14) 2 * cutoff else sin(phase) / (PI * x)
            val window = 0.42 + 0.5 * cos(PI * x / (RADIUS + 1)) +
                0.08 * cos(2 * PI * x / (RADIUS + 1))
            sinc * window
        }
        val sum = taps.sum()
        require(sum.isFinite() && abs(sum) > 1e-12)
        for (i in taps.indices) taps[i] /= sum
        taps
    }

    var inputFrames = 0L
        private set
    var outputFrames = 0L
        private set
    var saturatedFrames = 0L
        private set
    var output = 0f
        private set
    private var center = 0L
    private var phase = 0
    private var finishing = false

    /** Accept exactly one native mono sample. At most one output is ready. */
    fun push(sample: Float): Boolean {
        check(!finishing)
        require(sample.isFinite() && sample in -1f..1f && inputFrames < Long.MAX_VALUE)
        history[(inputFrames % TAPS).toInt()] = sample
        inputFrames++
        if (passthrough) {
            output = sample
            outputFrames++
            return true
        }
        // Avoid center + radius overflow; difference is nonnegative here.
        if (center >= inputFrames || inputFrames - center <= RADIUS) return false
        calculate()
        return true
    }

    /** Drain only output positions within the actual finite input length. */
    fun finishNext(): Boolean {
        finishing = true
        if (passthrough || center >= inputFrames) return false
        calculate()
        return true
    }

    private fun calculate() {
        val taps = coefficients[phase]
        var sum = 0.0
        for (i in 0 until TAPS) {
            val offset = i - RADIUS
            // Safe at either Long boundary, zero extension at file edges.
            if (offset < 0 && center < -offset || offset > 0 && center > Long.MAX_VALUE - offset)
                continue
            val at = center + offset
            if (at >= inputFrames) continue
            check(at >= maxOf(0L, inputFrames - TAPS)) { "resampler history overwritten" }
            sum += history[(at % TAPS).toInt()] * taps[i]
        }
        check(sum.isFinite()) { "nonfinite resampler output" }
        // Count actual Float32 saturation, not sub-ULP Double roundoff
        // at the mathematically valid full-scale boundary.
        val rounded = sum.toFloat()
        check(rounded.isFinite())
        if (rounded < -1f || rounded > 1f) saturatedFrames++
        output = rounded.coerceIn(-1f, 1f)
        check(outputFrames < Long.MAX_VALUE)
        outputFrames++
        val advanced = phase + step
        val frames = advanced / phases
        phase = advanced % phases
        center = if (center > Long.MAX_VALUE - frames) Long.MAX_VALUE else center + frames
    }
}
