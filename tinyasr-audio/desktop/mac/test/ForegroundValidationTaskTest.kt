package io.github.ictimon.tinyasr.audio.proposal

import kotlin.test.*
import kotlin.concurrent.atomics.*

class ForegroundValidationTaskTest {
    private open class Calls(private val fake:DesktopCalls=desktopHarnessCalls(),private val frames:Int=441):MacCalls,DesktopCalls by fake {
        var opens=0;var starts=0;var closes=0
        override fun create(rate:Int,channels:Int,capacity:Int)=fake.create(rate,channels,capacity)
        override fun pushFake(token:Long,firstFrame:Long,interleaved:FloatArray,frames:Int)=fake.pushFake(token,firstFrame,interleaved,frames)
        override fun prepare(format:IntArray):Long{
            opens++;format[0]=44100;format[1]=1
            return fake.create(44100,1,4096)
        }
        override fun start(token:Long):Int{
            starts++;check(fake.start(token)==DesktopResult.OK)
            return fake.pushFake(token,0,FloatArray(frames){.25f},frames)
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
    @OptIn(ExperimentalAtomicApi::class)
    @Test fun diagnosticPhaseDoesNotChangeActualSettlement(){
        val calls=Calls()
        val seen=AtomicReference<List<ForegroundPhase>>(emptyList())
        val signals=object:ForegroundSignals{
            override fun cached()=DesktopResult.OK
            override fun observe()=DesktopResult.OK
            override fun admit(phase:Int)=DesktopResult.OK
            override fun stop()=true
            override fun notePhase(phase:ForegroundPhase){
                while(true){
                    val old=seen.load()
                    if(seen.compareAndSet(old,old+phase))break
                }
                if(phase==ForegroundPhase.ReleaseEntered)error("inert diagnostic failure")
            }
        }
        val result=ForegroundValidationTask.run(signals,calls,"Native"){it.toString()}
        assertTrue(result.startsWith("Released Native."),result)
        assertEquals(listOf(ForegroundPhase.DriverStarted,ForegroundPhase.DrainRequested,
            ForegroundPhase.ReleaseEntered,ForegroundPhase.ReleaseSettled),seen.load())
        assertEquals(1,calls.closes)
    }
    @OptIn(ExperimentalAtomicApi::class)
    @Test fun latchedFocusLossAfterNativeStartDiscardsAggregateAndReleases(){
        val calls=Calls()
        val status=AtomicInt(DesktopResult.OK)
        val signals=object:ForegroundSignals{
            override fun cached()=status.load()
            override fun observe()=status.load()
            override fun admit(phase:Int)=status.load()
            override fun stop()=false
            override fun notePhase(phase:ForegroundPhase){
                if(phase==ForegroundPhase.DriverStarted)status.store(DesktopResult.HOST_INACTIVE)
            }
        }
        val result=ForegroundValidationTask.run(signals,calls,"Native"){it.toString()}
        assertTrue(result.startsWith("Native no successful capture."),result)
        assertTrue(result.contains("HostInactive"),result)
        assertTrue(result.contains("release Released"),result)
        assertFalse(result.contains("RMS"),result)
        assertEquals(1,calls.starts);assertEquals(1,calls.closes)
    }
    private fun runWithoutAggregate(signals:ForegroundSignals,calls:MacCalls):String {
        var rendered=false
        val result=ForegroundValidationTask.run(signals,calls,"Native"){rendered=true;"unexpected"}
        assertFalse(rendered,"failed attempt must not compute or render a successful RMS receipt")
        return result
    }
    @Test fun unavailableOrDeniedDriverPrepareHasNoLateStartOrAggregate() {
        for(reason in listOf(DesktopResult.DEVICE_UNAVAILABLE,DesktopResult.PERMISSION_DENIED,
            DesktopResult.DRIVER_ERROR)){
            val calls=object:Calls(){
                override fun prepare(format:IntArray):Long {opens++;return -reason.toLong()}
            }
            val result=runWithoutAggregate(Signals(),calls)
            assertTrue(result.startsWith("Native no successful capture."),result)
            assertTrue(result.contains(DesktopResult.fault(reason).toString()),result)
            // Prepare was admitted but returned no token; not a verified
            // physical release or a claim that driver open did not happen.
            assertTrue(result.contains("release not established"),result)
            assertTrue(result.contains("Aggregate discarded."),result)
            assertFalse(result.contains("RMS"),result)
            assertEquals(1,calls.opens);assertEquals(0,calls.starts);assertEquals(0,calls.closes)
        }
    }
    @Test fun nativeFaultAfterConsumedSyntheticPcmDiscardsInsteadOfRetrying() {
        for(reason in listOf(DesktopResult.DEVICE_LOST,DesktopResult.INTERRUPTED,
            DesktopResult.PRIVACY_MUTED,DesktopResult.PERMISSION_REVOKED,DesktopResult.DRIVER_ERROR)){
            val calls=object:Calls(frames=2400){
                var readFrames=0L
                var injected=false
                override fun read(token:Long,destination:FloatArray,metadata:LongArray):Int {
                    // The first 1920 frames traverse the actual C ring to the
                    // real common worker, enough for a nonempty 320f chunk.
                    if(readFrames>=1920 && !injected){
                        injected=true
                        assertEquals(reason,abort(token,reason))
                    }
                    val r=super.read(token,destination,metadata)
                    if(r==DesktopResult.OK)readFrames+=metadata[1]
                    return r
                }
            }
            val signals=object:ForegroundSignals{
                override fun cached()=DesktopResult.OK
                override fun observe()=DesktopResult.OK
                override fun admit(phase:Int)=DesktopResult.OK
                override fun stop()=false
            }
            val result=runWithoutAggregate(signals,calls)
            assertTrue(result.startsWith("Native no successful capture."),result)
            assertTrue(result.contains(DesktopResult.fault(reason).toString()),result)
            assertTrue(result.contains("release Released"),result)
            assertTrue(result.contains("Aggregate discarded."),result)
            assertFalse(result.contains("RMS"),result)
            assertTrue(calls.injected);assertTrue(calls.readFrames>=1920)
            assertEquals(1,calls.opens);assertEquals(1,calls.starts);assertEquals(1,calls.closes)
        }
    }
    @Test fun failedPhysicalReleaseCannotPublishDrainedAggregate() {
        val calls=object:Calls(){
            var receipt=-1
            override fun close(token:Long,terminal:IntArray):Int {
                assertEquals(DesktopResult.OK,super.close(token,terminal))
                receipt=terminal[0]
                return DesktopResult.DRIVER_ERROR
            }
        }
        val result=runWithoutAggregate(Signals(),calls)
        assertEquals(DesktopResult.DRAINED,calls.receipt)
        assertTrue(result.startsWith("Native no successful capture."),result)
        assertTrue(result.contains("release Failed"),result)
        assertTrue(result.contains("Aggregate discarded."),result)
        assertFalse(result.contains("RMS"),result)
        assertEquals(1,calls.opens);assertEquals(1,calls.starts);assertEquals(1,calls.closes)
    }
    @OptIn(ExperimentalAtomicApi::class)
    @Test fun lateHostLatchAtReleaseSettlementCannotExposeAnAggregate() {
        for(reason in listOf(DesktopResult.PERMISSION_REVOKED,DesktopResult.HOST_INACTIVE)){
            val calls=Calls()
            val status=AtomicInt(DesktopResult.OK)
            val signals=object:ForegroundSignals{
                override fun cached()=status.load()
                override fun observe()=status.load()
                override fun admit(phase:Int)=status.load()
                override fun stop()=true
                override fun notePhase(phase:ForegroundPhase){
                    if(phase==ForegroundPhase.ReleaseSettled)status.store(reason)
                }
            }
            val result=runWithoutAggregate(signals,calls)
            assertTrue(result.startsWith("Native no successful capture."),result)
            assertTrue(result.contains(DesktopResult.fault(reason).toString()),result)
            assertTrue(result.contains("release Released"),result)
            assertTrue(result.contains("Aggregate discarded."),result)
            assertFalse(result.contains("RMS"),result)
            assertEquals(1,calls.opens);assertEquals(1,calls.starts);assertEquals(1,calls.closes)
        }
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
