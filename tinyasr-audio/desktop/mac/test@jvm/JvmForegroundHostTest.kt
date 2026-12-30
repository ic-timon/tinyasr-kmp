package tinyasr.audio.proposal

import kotlin.test.*

class JvmForegroundHostTest {
    private class Calls(private val fake:DesktopCalls=desktopHarnessCalls()):MacCalls,DesktopCalls by fake {
        var opens=0;var closes=0
        override fun create(rate:Int,channels:Int,capacity:Int)=fake.create(rate,channels,capacity)
        override fun pushFake(token:Long,firstFrame:Long,interleaved:FloatArray,frames:Int)=fake.pushFake(token,firstFrame,interleaved,frames)
        override fun prepare(format:IntArray):Long {
            opens++;format[0]=48000;format[1]=1;return fake.create(48000,1,4096)
        }
        override fun start(token:Long):Int {
            check(fake.start(token)==DesktopResult.OK)
            return fake.pushFake(token,0,FloatArray(480){.125f},480)
        }
        override fun close(token:Long,terminal:IntArray):Int {closes++;return fake.close(token,terminal)}
    }
    private class Signals(private val status:Int):JvmForegroundSignals{
        override fun cached()=status
        override fun observe()=status
        override fun admit(phase:Int)=status
        override fun stop()=true
    }
    @Test fun actualTaskAggregatesOnlyCanonical16kAndRelease(){
        val calls=Calls()
        val result=JvmForegroundHost.runTask(Signals(DesktopResult.OK),calls)
        assertTrue(result.startsWith("Released JVM. 160 16 kHz mono frames, input 48000 Hz / 1 channels, RMS "),result)
        assertEquals(1,calls.opens);assertEquals(1,calls.closes)
    }
    @Test fun deniedBeforeAdmissionNeverOpens(){
        val calls=Calls()
        val result=JvmForegroundHost.runTask(Signals(DesktopResult.PERMISSION_REVOKED),calls)
        assertTrue(result.startsWith("JVM no successful capture."),result)
        assertEquals(0,calls.opens);assertEquals(0,calls.closes)
    }
}
