package io.github.ictimon.tinyasr.audio.proposal

import kotlinx.coroutines.*
import kotlinx.coroutines.flow.collect
import kotlinx.coroutines.test.*
import kotlin.math.PI
import kotlin.math.sin
import kotlin.random.Random
import kotlin.test.*

private class DesktopBackend(
    private val scope:CoroutineScope,
    private val format:NativeAudioFormat,
    private val capacity:Int,
    private val chunk:Int=137,
    private val read:Int=67,
    private val wrap:(DesktopFakeInput)->MonoCaptureInput={it},
):CaptureBackend {
    lateinit var port:DesktopFakeInput
        private set
    override val capabilities=CaptureCapabilities(CaptureSupport.Available,AuthorizationPath.HostPermission)
    override suspend fun inspect()=AccessSnapshot(PermissionObservation.Granted)
    override suspend fun prepare(request:MicrophoneRequest):Preparation=
        Preparation.Prepared(object:PreparedCapture {
            override suspend fun start():CaptureBackendSession {
                port=DesktopFakeInput.open(format,capacity)
                try{return BufferedCaptureSession(wrap(port),scope,chunk,read,1)}
                catch(failure:Throwable){port.closeInput(false);throw failure}
            }
            override suspend fun abandon(){}
        })
}

@OptIn(ExperimentalCoroutinesApi::class)
class DesktopBridgeTest {
    @Test fun actualNativeAbiTokenLifecycleMetadataAndBounds() {
        val c=desktopHarnessCalls()
        assertEquals(1,c.version())
        assertEquals(-DesktopResult.INVALID_ARGUMENT.toLong(),c.create(22050,1,8))
        assertEquals(-DesktopResult.INVALID_ARGUMENT.toLong(),c.create(48000,9,8))
        val h=c.create(48000,2,4)
        assertTrue(h>0)
        try {
            assertEquals(DesktopResult.NOT_STARTED,c.status(h))
            val a=floatArrayOf(1f,-1f,0.5f,0.5f,-1f,-1f)
            assertEquals(DesktopResult.NOT_STARTED,c.pushFake(h,0,a,3))
            assertEquals(DesktopResult.OK,c.start(h))
            assertEquals(DesktopResult.BAD_STATE,c.start(h))
            assertEquals(DesktopResult.OK,c.pushFake(h,0,a,3))
            val meta=LongArray(2);val pair=FloatArray(2)
            assertEquals(DesktopResult.OK,c.read(h,pair,meta))
            assertContentEquals(longArrayOf(0,2),meta)
            assertContentEquals(floatArrayOf(0f,0.5f),pair)
            val b=floatArrayOf(1f,1f,0.25f,-0.75f,0f,0f)
            assertEquals(DesktopResult.OK,c.pushFake(h,3,b,3))
            assertEquals(DesktopResult.STOPPED,c.seal(h))
            assertEquals(DesktopResult.STOPPED,c.pushFake(h,6,b,3))
            val tail=FloatArray(4)
            assertEquals(DesktopResult.INVALID_ARGUMENT,c.read(h,tail,LongArray(1)))
            assertEquals(DesktopResult.OK,c.read(h,tail,meta))
            assertContentEquals(longArrayOf(2,4),meta)
            assertContentEquals(floatArrayOf(-1f,1f,-0.25f,0f),tail)
            assertEquals(DesktopResult.DRAINED,c.read(h,tail,meta))
            assertContentEquals(longArrayOf(0,0),meta)
            val terminal=IntArray(1)
            assertEquals(DesktopResult.OK,c.close(h,terminal))
            assertEquals(DesktopResult.DRAINED,terminal[0])
            assertEquals(DesktopResult.STALE,c.close(h,terminal))
            assertEquals(DesktopResult.STALE,terminal[0])
            assertEquals(DesktopResult.STALE,c.read(h,tail,meta))
            assertEquals(DesktopResult.STALE,c.status(Long.MAX_VALUE))
            assertEquals(DesktopResult.STALE,c.status(-1))
        }finally{c.close(h,IntArray(1))}
    }

    @Test fun actualNativeCallbackInvalidAndOverrunAreStickyAndNoPacket() {
        val c=desktopHarnessCalls()
        for(mode in listOf("nan","gap","replay","oversize","overrun","channels","unplug")){
            val h=c.create(44100,1,4);assertTrue(h>0);c.start(h)
            try{
                val result=when(mode){
                    "nan"->c.pushFake(h,0,floatArrayOf(0f,Float.NaN),2)
                    "gap"->c.pushFake(h,1,floatArrayOf(0f),1)
                    "replay"->{assertEquals(DesktopResult.OK,c.pushFake(h,0,floatArrayOf(0f),1));c.pushFake(h,0,floatArrayOf(0f),1)}
                    "oversize"->c.pushFake(h,0,FloatArray(4097),4097)
                    "overrun"->c.pushFake(h,0,FloatArray(5),5)
                    "channels"->c.pushFake(h,0,floatArrayOf(0f,0f),1)
                    else->c.abort(h,DesktopResult.DEVICE_LOST)
                }
                val expected=when(mode){"overrun"->DesktopResult.OVERRUN;"unplug"->DesktopResult.DEVICE_LOST;else->DesktopResult.INVALID_PCM}
                assertEquals(expected,result,mode)
                assertEquals(expected,c.abort(h,DesktopResult.ABORTED))
                val meta=longArrayOf(99,99)
                assertEquals(expected,c.read(h,FloatArray(4),meta))
                assertContentEquals(longArrayOf(0,0),meta)
                val receipt=IntArray(1)
                assertEquals(DesktopResult.OK,c.close(h,receipt))
                assertEquals(expected,receipt[0])
            }finally{c.close(h,IntArray(1))}
        }
    }

    @Test fun actualBridgeDownmixResampleAndFramePositionsMatchAcceptedOracle() = runTest {
        for(rate in listOf(44_100,48_000)) {
            val frames=3217
            val stereo=FloatArray(frames*2){i->
                (if(i%2==0)0.6*sin(2*PI*1000*(i/2)/rate)else 0.2*sin(2*PI*733*(i/2)/rate)).toFloat()
            }
            val mono=FloatArray(frames){((stereo[it*2].toDouble()+stereo[it*2+1])/2).toFloat()}
            val expected=converted(rate,mono).samples
            val actual=FloatArray(expected.size);var count=0
            val backend=DesktopBackend(this,NativeAudioFormat(rate,2),frames)
            MicrophoneHost(backend).withMicrophone { mic ->
                val random=Random(42);var at=0
                while(at<frames) {
                    val n=minOf(frames-at,random.nextInt(1,93))
                    assertEquals(DesktopResult.OK,backend.port.pushFake(at.toLong(),stereo.copyOfRange(at*2,(at+n)*2),n))
                    at+=n
                }
                mic.stop()
                mic.chunks.collect {
                    assertEquals(count.toLong(),it.firstFrame)
                    assertTrue(it.frameCount in 1..137)
                    it.copySamples().copyInto(actual,count);count+=it.frameCount
                }
                assertEquals(CaptureOutcome.Delivered(expected.size.toLong()),mic.state.value.outcome)
                assertEquals(CaptureRelease.Released,mic.state.value.release)
            }
            assertContentEquals(expected,actual)
            assertEquals(expected.size,count);assertTrue(backend.port.isAborted) // token revoked after release
        }
    }

    @Test fun nativeOverrunWhileConsumerSuspendedAbortsWithoutNewChunk() = runTest {
        val backend=DesktopBackend(this,NativeAudioFormat(16000,1),16,4,8)
        val entered=CompletableDeferred<Unit>();val proceed=CompletableDeferred<Unit>()
        var mic:Microphone?=null;var admitted=0
        val task=async{
            assertFailsWith<CaptureException>{
                MicrophoneHost(backend).withMicrophone { m ->
                    mic=m
                    assertEquals(DesktopResult.OK,backend.port.pushFake(0,FloatArray(8){0.1f},8))
                    m.chunks.collect{admitted+=it.frameCount;entered.complete(Unit);proceed.await()}
                }
            }.fault
        }
        entered.await()
        assertEquals(DesktopResult.OK,backend.port.pushFake(8,FloatArray(16){0.1f},16))
        assertEquals(DesktopResult.OVERRUN,backend.port.pushFake(24,floatArrayOf(0f),1))
        advanceTimeBy(2);runCurrent()
        assertEquals(CaptureOutcome.Aborted(CaptureFault.Overrun),mic!!.state.value.outcome)
        assertEquals(CaptureRelease.Released,mic!!.state.value.release)
        proceed.complete(Unit)
        assertEquals(CaptureFault.Overrun,task.await());assertEquals(4,admitted)
    }

    @Test fun simulatedUnplugPrivacyRevocationAndInterruptionAreTypedAndNoRestart() = runTest {
        for((native,fault) in listOf(DesktopResult.DEVICE_LOST to CaptureFault.DeviceLost,
            DesktopResult.PERMISSION_REVOKED to CaptureFault.PermissionRevoked,
            DesktopResult.INTERRUPTED to CaptureFault.Interrupted)){
            val backend=DesktopBackend(this,NativeAudioFormat(48000,1),64)
            var m:Microphone?=null
            assertEquals(fault,assertFailsWith<CaptureException>{
                MicrophoneHost(backend).withMicrophone { mic ->
                    m=mic;assertEquals(native,backend.port.fakeFault(native))
                    advanceTimeBy(2);runCurrent()
                    assertEquals(CaptureOutcome.Aborted(fault),mic.state.value.outcome)
                }
            }.fault)
            assertEquals(CaptureRelease.Released,m!!.state.value.release)
            assertEquals(DesktopResult.STALE,backend.port.pushFake(0,floatArrayOf(0f),1))
        }
    }

    @Test fun nativeCloseReceiptFaultAfterWorkerEofPreventsFalseDelivery() = runTest {
        for((native,expected) in listOf(DesktopResult.DEVICE_LOST to CaptureFault.DeviceLost,
            DesktopResult.ABORTED to CaptureFault.ClosedBeforeEof)) {
            val entered=CompletableDeferred<Unit>();val proceed=CompletableDeferred<Unit>()
            val backend=DesktopBackend(this,NativeAudioFormat(16000,1),8,wrap={port->
                object:MonoCaptureInput by port {
                    override suspend fun closeInput(normalDrain:Boolean) {
                        // Actual native close is held before admission; monitor
                        // already stopped, so only native terminal receipt can
                        // carry this late first fault across the release boundary.
                        entered.complete(Unit);proceed.await();port.closeInput(normalDrain)
                    }
                }
            })
            var captured:Microphone?=null
            val task=async {
                assertFailsWith<CaptureException> {
                    MicrophoneHost(backend).withMicrophone { mic ->
                        captured=mic;mic.stop();mic.chunks.collect{}
                    }
                }.fault
            }
            entered.await()
            assertEquals(CapturePhase.Draining,captured!!.state.value.phase)
            assertEquals(native,backend.port.fakeFault(native))
            proceed.complete(Unit)
            assertEquals(expected,task.await())
            assertEquals(CaptureOutcome.Aborted(expected),captured!!.state.value.outcome)
            assertEquals(CaptureRelease.Released,captured!!.state.value.release)
        }
    }

    @Test fun separateNativeCloseRetainsFirstFaultAndReleaseIsIdempotent() = runTest {
        val input=DesktopFakeInput.open(NativeAudioFormat(16000,1),4)
        input.seal()
        assertTrue(input.drained())
        assertEquals(DesktopResult.DEVICE_LOST,input.fakeFault(DesktopResult.DEVICE_LOST))
        input.closeInput(true);input.closeInput(true)
        assertEquals(CaptureFault.DeviceLost,input.fault)
        assertTrue(input.isAborted)
    }
}
