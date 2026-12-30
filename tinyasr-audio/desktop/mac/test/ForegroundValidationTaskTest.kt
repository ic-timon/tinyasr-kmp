package tinyasr.audio.proposal

import kotlin.test.*

class ForegroundValidationTaskTest {
    private class Calls(private val fake:DesktopCalls=desktopHarnessCalls()):MacCalls,DesktopCalls by fake {
        var opens=0;var starts=0;var closes=0
        override fun create(rate:Int,channels:Int,capacity:Int)=fake.create(rate,channels,capacity)
        override fun pushFake(token:Long,firstFrame:Long,interleaved:FloatArray,frames:Int)=fake.pushFake(token,firstFrame,interleaved,frames)
        override fun prepare(format:IntArray):Long{
            opens++;format[0]=44100;format[1]=1
            return fake.create(44100,1,4096)
        }
        override fun start(token:Long):Int{
            starts++;check(fake.start(token)==DesktopResult.OK)
            return fake.pushFake(token,0,FloatArray(441){.25f},441)
        }
        override fun close(token:Long,terminal:IntArray):Int{closes++;return fake.close(token,terminal)}
    }
    private class Signals(private val rejectedPhase:Int?=null,private val reason:Int=DesktopResult.ABORTED):ForegroundSignals {
        override fun cached()=DesktopResult.OK
        override fun observe()=DesktopResult.OK
        override fun admit(phase:Int)=if(phase==rejectedPhase)reason else DesktopResult.OK
        override fun stop()=true
    }
    @Test fun actualCommonTaskNativeLabelCountsBothNativeAndCanonicalFrames(){
        val calls=Calls()
        val result=ForegroundValidationTask.run(Signals(),calls,"Native"){it.toString()}
        assertTrue(result.startsWith("Released Native. 160 16 kHz mono frames, input 44100 Hz / 1 channels, RMS "),result)
        assertTrue(result.contains("Native input 441 frames."),result)
        assertEquals(1,calls.opens);assertEquals(1,calls.starts);assertEquals(1,calls.closes)
    }
    @Test fun gateRefusalBeforePrepareOrStartDiscardsAndReleasesExactlyOnce(){
        for(reason in listOf(DesktopResult.ABORTED,DesktopResult.PERMISSION_REVOKED,DesktopResult.HOST_INACTIVE)){
            for(phase in listOf(4,8)){
                val calls=Calls()
                val result=ForegroundValidationTask.run(Signals(phase,reason),calls,"Native"){it.toString()}
                assertTrue(result.startsWith("Native no successful capture."),result)
                assertTrue(result.contains(if(reason==DesktopResult.ABORTED)"Cancelled" else if(reason==DesktopResult.PERMISSION_REVOKED)"PermissionRevoked" else "HostInactive"),result)
                assertTrue(result.contains(if(phase==4)"release no resource acquired" else "release Released"),result)
                assertEquals(if(phase==4)0 else 1,calls.opens)
                assertEquals(if(phase==4)0 else 1,calls.closes)
                assertEquals(0,calls.starts)
            }
        }
    }
}
