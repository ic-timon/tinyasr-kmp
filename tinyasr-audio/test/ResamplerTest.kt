package io.github.ictimon.tinyasr.audio

import kotlin.math.*
import kotlin.test.*
import kotlin.time.TimeSource

internal data class Resampled(val samples: FloatArray,val saturated: Long)

internal fun converted(rate: Int, samples: FloatArray): Resampled {
    val converter=RationalResampler(rate)
    val output=FloatArray(RationalResampler.expectedFrames(samples.size.toLong(),rate).toInt())
    var count=0
    samples.forEach { if(converter.push(it)) output[count++]=converter.output }
    while(converter.finishNext()) output[count++]=converter.output
    assertEquals(output.size,count)
    assertEquals(count.toLong(),converter.outputFrames)
    assertTrue(output.all{it.isFinite() && it in -1f..1f})
    assertFalse(converter.finishNext())
    return Resampled(output,converter.saturatedFrames)
}

class ResamplerTest {
    private fun amplitude(samples: FloatArray,frequency: Int): Double {
        val start=256
        val end=samples.size-256
        var real=0.0;var imag=0.0
        for(i in start until end) {
            val angle=2*PI*frequency*i/16000
            real+=samples[i]*cos(angle);imag+=samples[i]*sin(angle)
        }
        return 2*sqrt(real*real+imag*imag)/(end-start)
    }
    private fun sine(rate:Int,freq:Int,n:Int=rate):FloatArray =
        FloatArray(n){(0.5*sin(2*PI*freq*it/rate)).toFloat()}

    @Test fun exactLengthAndPassThroughAtShortAndFractionalBoundaries() {
        for(rate in listOf(16_000,44_100,48_000)) {
            for(n in listOf(0,1,2,3,31,63,64,65,127,159,160,161,441,480,1023)) {
                val samples=FloatArray(n){(it%19-9)/20f}
                val result=converted(rate,samples)
                assertEquals(((n.toLong()*16000+rate-1)/rate).toInt(),result.samples.size)
                if(rate==16_000)assertContentEquals(samples,result.samples)
                assertEquals(0L,result.saturated)
            }
            val huge=RationalResampler.expectedFrames(Long.MAX_VALUE,rate)
            assertTrue(huge in 1..Long.MAX_VALUE)
        }
    }

    @Test fun unityPassbandAndMeasuredAntiAliasAtBothRates() {
        for(rate in listOf(44_100,48_000)) {
            val pass=converted(rate,sine(rate,1000))
            val mid=converted(rate,sine(rate,6000))
            val rejected=converted(rate,sine(rate,10_000))
            val a=amplitude(pass.samples,1000)
            val m=amplitude(mid.samples,6000)
            // 10 kHz at 16 kHz would alias to 6 kHz without low-pass.
            val alias=amplitude(rejected.samples,6000)
            val dc=converted(rate,FloatArray(rate){0.25f})
            val steady=dc.samples.copyOfRange(256,dc.samples.size-256)
            println("rate=$rate pass1k=$a pass6k=$m alias10k=$alias dcMin="+steady.min()+" dcMax="+steady.max())
            assertTrue(abs(a-0.5)<0.003)
            assertTrue(abs(m-0.5)<0.006)
            assertTrue(alias<0.0005)
            assertTrue(steady.all{abs(it-0.25f)<1e-5f})
            assertEquals(0L,pass.saturated);assertEquals(0L,mid.saturated);assertEquals(0L,rejected.saturated)
        }
    }

    @Test fun impulseStepAndAlternatingExtremesExplicitSaturationCounts() {
        for(rate in listOf(44_100,48_000)) {
            val impulse=converted(rate,FloatArray(1024){if(it==512)1f else 0f})
            val step=converted(rate,FloatArray(1024){if(it<512)-1f else 1f})
            val alternating=converted(rate,FloatArray(1024){if(it%2==0)1f else -1f})
            println("rate=$rate saturations impulse="+impulse.saturated+" step="+step.saturated+" alternating="+alternating.saturated)
            assertEquals(0L,impulse.saturated)
            assertTrue(impulse.samples.any{it!=0f})
            assertEquals(if(rate==44_100)47L else 42L,step.saturated)
            assertEquals(0L,alternating.saturated)
            assertTrue(step.samples.count{abs(it)==1f}>=step.saturated)
            assertTrue(alternating.samples.copyOfRange(80,alternating.samples.size-80).all{abs(it)<0.001f})
        }
    }

    @Test fun rejectInvalidInputRatherThanClipOrPropagateNonfinite() {
        for(value in listOf(Float.NaN,Float.POSITIVE_INFINITY,Float.NEGATIVE_INFINITY,1.001f,-1.001f)) {
            val converter=RationalResampler(48_000)
            assertFailsWith<IllegalArgumentException>{converter.push(value)}
            assertEquals(0L,converter.inputFrames)
        }
    }
    @Test fun measuredSyntheticWorkerThroughputWithoutPerformancePromise() {
        // Ten seconds each, deterministic arithmetic, no timer threshold.
        // Measurement excludes input creation and real callback/sink/backend.
        for(rate in listOf(44_100,48_000)) {
            val input=FloatArray(rate*10){(0.2*sin(2*PI*1000*it/rate)).toFloat()}
            val converter=RationalResampler(rate)
            val mark=TimeSource.Monotonic.markNow()
            var outputs=0L
            input.forEach{if(converter.push(it))outputs++}
            while(converter.finishNext())outputs++
            val elapsed=mark.elapsedNow()
            assertEquals(160_000L,outputs)
            println("rate=$rate worker 10s synthetic elapsed="+elapsed+" RTF="+(elapsed.inWholeNanoseconds/1e10))
        }
    }

}
