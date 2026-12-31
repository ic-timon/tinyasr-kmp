package io.github.ictimon.tinyasr.audio

import kotlin.test.*

class IosTapIngressTest {
    @Test fun alreadyAdmittedCallbackDrainsAtNormalStop() {
        val input=IosTapIngress(NativeAudioFormat(48000,2))
        assertTrue(input.begin(-7,true,2))
        input.buffer[0]=.25f;input.buffer[1]=.75f
        input.buffer[2]=.5f;input.buffer[3]=-.5f
        input.stop()
        input.commit();input.end()
        assertFalse(input.begin(-5,true,1))
        input.ring.seal()
        val output=FloatArray(2)
        assertEquals(2,input.ring.readInto(output))
        assertContentEquals(floatArrayOf(.5f,0f),output)
        assertTrue(input.ring.drained())
    }

    @Test fun acceptsWholeNativeTapAtSdkBounds() {
        val input=IosTapIngress(NativeAudioFormat(48000,1))
        assertTrue(input.begin(0,true,4800))
        input.buffer.fill(.25f,0,4800)
        input.commit();input.end()
        assertEquals(4800,input.ring.readInto(FloatArray(4800)))
        assertTrue(input.begin(4800,true,19200))
        input.buffer.fill(.25f,0,19200)
        input.commit();input.end()
        assertEquals(19200,input.ring.readInto(FloatArray(19200)))
        assertFalse(input.begin(24000,true,19201))
        assertEquals(CaptureFault.InvalidPcm,input.fault)
    }

    @Test fun rejectsGapConcurrentProducerAndAbortWithoutDelivery() {
        fun offer(input:IosTapIngress,time:Long){
            assertTrue(input.begin(time,true,1));input.buffer[0]=.25f;input.commit();input.end()
        }
        val invalidTime=IosTapIngress(NativeAudioFormat(16000,1))
        assertFalse(invalidTime.begin(0,false,1))
        assertEquals(CaptureFault.InvalidPcm,invalidTime.fault)
        val gap=IosTapIngress(NativeAudioFormat(16000,1))
        offer(gap,100)
        assertFalse(gap.begin(102,true,1))
        assertEquals(CaptureFault.InvalidPcm,gap.fault)
        assertEquals(0,gap.ring.readInto(FloatArray(1)))
        val concurrent=IosTapIngress(NativeAudioFormat(44100,1))
        assertTrue(concurrent.begin(0,true,1))
        assertFalse(concurrent.begin(0,true,1))
        concurrent.commit();concurrent.end()
        assertEquals(CaptureFault.InvalidPcm,concurrent.fault)
        assertEquals(0,concurrent.ring.readInto(FloatArray(1)))
        val aborted=IosTapIngress(NativeAudioFormat(16000,1))
        assertTrue(aborted.begin(0,true,1));aborted.buffer[0]=.5f;aborted.abort()
        aborted.commit();aborted.end()
        assertEquals(0,aborted.ring.readInto(FloatArray(1)))
        assertFalse(aborted.begin(1,true,1))
    }
}
