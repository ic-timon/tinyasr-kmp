package io.github.ictimon.tinyasr.audio

import kotlinx.coroutines.*
import kotlinx.coroutines.flow.collect
import kotlinx.coroutines.test.*
import kotlin.math.PI
import kotlin.math.sin
import kotlin.random.Random
import kotlin.test.*

/** In-memory host adapter; no permission/device calls. Starts data plane only
 * after the accepted explicit authorization scope consumes its permit. */
internal class MemoryCaptureBackend(
    val ring: NativeAudioRing,
    private val scope: CoroutineScope,
    private val chunkFrames: Int=320,
    private val readFrames: Int=480,
) : CaptureBackend {
    lateinit var plane: BufferedCaptureSession
        private set
    override val capabilities=CaptureCapabilities(CaptureSupport.Available,AuthorizationPath.HostPermission)
    override suspend fun inspect()=AccessSnapshot(PermissionObservation.Granted)
    override suspend fun prepare(request:MicrophoneRequest):Preparation =
        Preparation.Prepared(object:PreparedCapture {
            override suspend fun start():CaptureBackendSession {
                plane=BufferedCaptureSession(ring,scope,chunkFrames,readFrames,1)
                return plane
            }
            override suspend fun abandon(){}
        })
}

@OptIn(ExperimentalCoroutinesApi::class)
class BufferedCaptureSessionTest {
    private suspend fun record(
        scope: CoroutineScope, rate:Int, interleaved:FloatArray,
        partitions:List<Int>, readFrames:Int,
    ):Pair<FloatArray,List<Int>> {
        val frames=interleaved.size/2
        val ring=NativeAudioRing(NativeAudioFormat(rate,2),frames+1)
        val backend=MemoryCaptureBackend(ring,scope,chunkFrames=137,readFrames=readFrames)
        val output=FloatArray(RationalResampler.expectedFrames(frames.toLong(),rate).toInt())
        val sizes=mutableListOf<Int>()
        var count=0
        MicrophoneHost(backend).withMicrophone { mic ->
            var first=0
            for(requested in partitions) {
                if(first==frames)break
                val n=minOf(requested,frames-first)
                assertEquals(OfferResult.Accepted,ring.offer(first.toLong(),interleaved,first*2,n))
                first+=n
            }
            assertEquals(frames,first)
            mic.stop();mic.stop()
            assertEquals(CapturePhase.Draining,mic.state.value.phase)
            mic.chunks.collect {
                assertEquals(count.toLong(),it.firstFrame)
                assertTrue(it.frameCount in 1..137)
                it.copySamples().copyInto(output,count)
                count+=it.frameCount;sizes+=it.frameCount
            }
            assertEquals(CaptureOutcome.Delivered(count.toLong()),mic.state.value.outcome)
            assertEquals(CaptureRelease.Released,mic.state.value.release)
        }
        assertEquals(output.size,count)
        assertEquals(0L,backend.plane.saturatedFrames)
        return output to sizes
    }

    @Test fun differentNativeAndWorkerPartitionsHaveIdenticalOutputAndTail() = runTest {
        for(rate in listOf(44_100,48_000)) {
            val frames=3217
            val interleaved=FloatArray(frames*2){i->
                val x=2*PI*1000*(i/2)/rate
                (if(i%2==0)0.65*sin(x) else 0.15*sin(x)).toFloat()
            }
            val mono=FloatArray(frames){i->((interleaved[2*i].toDouble()+interleaved[2*i+1])/2).toFloat()}
            val expected=converted(rate,mono).samples
            val whole=record(this,rate,interleaved,listOf(frames),4096)
            assertContentEquals(expected,whole.first)
            for(seed in 0..3) {
                val rng=Random(seed)
                val parts=List(frames){rng.nextInt(1,193)}
                val result=record(this,rate,interleaved,parts,1+seed*97)
                assertContentEquals(whole.first,result.first)
                assertEquals(whole.second,result.second)
            }
            assertEquals(expected.size%137,whole.second.last())
            assertTrue(whole.second.dropLast(1).all{it==137})
        }
    }

    @Test fun stopFromCollectorDrainsAlreadyAdmittedTailWithoutWaitingForCollector() = runTest {
        val ring=NativeAudioRing(NativeAudioFormat(16_000,1),64)
        val backend=MemoryCaptureBackend(ring,this,chunkFrames=4,readFrames=9)
        val seen=mutableListOf<Float>()
        MicrophoneHost(backend).withMicrophone { mic ->
            val samples=FloatArray(11){it/16f}
            assertEquals(OfferResult.Accepted,ring.offer(0,samples,0,samples.size))
            mic.chunks.collect{chunk->
                seen+=chunk.copySamples().toList()
                if(seen.size==4) {
                    mic.stop()
                    assertEquals(OfferResult.Stopped,ring.offer(11,floatArrayOf(0f),0,1))
                }
            }
            assertEquals(samples.toList(),seen)
            assertEquals(CaptureOutcome.Delivered(11),mic.state.value.outcome)
        }
    }

    @Test fun slowConsumerOverrunAbortsWhileReaderSuspended() = runTest {
        val ring=NativeAudioRing(NativeAudioFormat(16_000,1),16)
        val backend=MemoryCaptureBackend(ring,this,chunkFrames=4,readFrames=8)
        val entered=CompletableDeferred<Unit>();val proceed=CompletableDeferred<Unit>()
        var captured:Microphone?=null;var admitted=0
        val task=async {
            assertFailsWith<CaptureException>{
                MicrophoneHost(backend).withMicrophone { mic ->
                    captured=mic
                    assertEquals(OfferResult.Accepted,ring.offer(0,FloatArray(8){0.1f},0,8))
                    mic.chunks.collect {
                        admitted+=it.frameCount;entered.complete(Unit)
                        proceed.await()
                    }
                }
            }.fault
        }
        entered.await()
        // Worker already owns 8 frames; ring has exact capacity 16. Next
        // block fills it, next one fails atomically while collector is stuck.
        assertEquals(OfferResult.Accepted,ring.offer(8,FloatArray(16){0.2f},0,16))
        assertEquals(OfferResult.Overrun,ring.offer(24,floatArrayOf(0.3f),0,1))
        advanceTimeBy(2);runCurrent()
        assertEquals(CaptureOutcome.Aborted(CaptureFault.Overrun),captured!!.state.value.outcome)
        assertEquals(CaptureRelease.Released,captured!!.state.value.release)
        proceed.complete(Unit)
        assertEquals(CaptureFault.Overrun,task.await())
        assertEquals(4,admitted)
        assertEquals(24L,ring.publishedFrames)
    }

    @Test fun cancellationDropsTailAndDoesNotReportDelivered() = runTest {
        val ring=NativeAudioRing(NativeAudioFormat(48_000,1),512)
        val backend=MemoryCaptureBackend(ring,this,chunkFrames=8,readFrames=150)
        val entered=CompletableDeferred<Unit>();var captured:Microphone?=null
        val task=launch {
            MicrophoneHost(backend).withMicrophone { mic ->
                captured=mic
                ring.offer(0,FloatArray(256){0.2f},0,256)
                mic.stop()
                mic.chunks.collect { entered.complete(Unit);awaitCancellation() }
            }
        }
        entered.await();task.cancelAndJoin()
        assertEquals(CaptureOutcome.Aborted(CaptureFault.Cancelled),captured!!.state.value.outcome)
        assertEquals(CaptureRelease.Released,captured!!.state.value.release)
        assertTrue(ring.isAborted)
        assertEquals(OfferResult.Aborted,ring.offer(256,floatArrayOf(0f),0,1))
    }

    @Test fun duplicateCollectorAndExplicitCloseRaceDoNotDrainFalseSuccess() = runTest {
        val ring=NativeAudioRing(NativeAudioFormat(16_000,1),32)
        val backend=MemoryCaptureBackend(ring,this,chunkFrames=4,readFrames=8)
        val entered=CompletableDeferred<Unit>();val proceed=CompletableDeferred<Unit>()
        var capture:Microphone?=null
        val failure=assertFailsWith<CaptureException>{
            MicrophoneHost(backend).withMicrophone { mic ->
                capture=mic
                ring.offer(0,FloatArray(8){0.2f},0,8)
                coroutineScope {
                    val collecting=async {
                        assertFailsWith<CaptureException>{mic.chunks.collect{entered.complete(Unit);proceed.await()}}
                    }
                    entered.await()
                    assertEquals(CaptureFault.AlreadyConsumed,assertFailsWith<CaptureException>{mic.chunks.collect{}}.fault)
                    val close1=launch{mic.close()}
                    val close2=launch{mic.close()}
                    close1.join();close2.join()
                    proceed.complete(Unit);collecting.await()
                }
            }
        }
        assertEquals(CaptureFault.ClosedBeforeEof,failure.fault)
        assertEquals(CaptureOutcome.Aborted(CaptureFault.ClosedBeforeEof),capture!!.state.value.outcome)
        assertTrue(ring.isAborted)
    }

    @Test fun invalidNativeIndexWhileIdleFaultsWithoutCollectorOrRestart() = runTest {
        val ring=NativeAudioRing(NativeAudioFormat(16_000,1),16)
        val backend=MemoryCaptureBackend(ring,this)
        var capture:Microphone?=null
        val failure=assertFailsWith<CaptureException> {
            MicrophoneHost(backend).withMicrophone { mic ->
                capture=mic
                assertEquals(OfferResult.InvalidPcm,ring.offer(1,floatArrayOf(0f),0,1))
                advanceTimeBy(2);runCurrent()
                assertEquals(CaptureOutcome.Aborted(CaptureFault.InvalidPcm),mic.state.value.outcome)
            }
        }
        assertEquals(CaptureFault.InvalidPcm,failure.fault)
        assertEquals(CaptureRelease.Released,capture!!.state.value.release)
    }
    @Test fun liveProducerSmallWrappingRingAndFractionalDrainMatchOfflineOracle() = runTest {
        for(rate in listOf(44_100,48_000)) {
            val frames=5003;val samples=FloatArray(frames){(0.4*sin(2*PI*1000*it/rate)).toFloat()}
            val expected=converted(rate,samples).samples
            val ring=NativeAudioRing(NativeAudioFormat(rate,1),97)
            val backend=MemoryCaptureBackend(ring,this,chunkFrames=29,readFrames=17)
            val actual=FloatArray(expected.size);var at=0
            MicrophoneHost(backend).withMicrophone { mic ->
                coroutineScope {
                    val producer=launch {
                        val rng=Random(123);var first=0
                        while(first<frames) {
                            val n=minOf(rng.nextInt(1,32),frames-first)
                            // Synthetic producer waits OUTSIDE callback to
                            // model valid pacing. Real callbacks never wait.
                            while(ring.publishedFrames-ring.consumedFrames+n>ring.capacityFrames) delay(1)
                            assertEquals(OfferResult.Accepted,ring.offer(first.toLong(),samples,first,n))
                            first+=n
                        }
                        mic.stop()
                    }
                    mic.chunks.collect { chunk ->
                        assertEquals(at.toLong(),chunk.firstFrame)
                        chunk.copySamples().copyInto(actual,at);at+=chunk.frameCount
                    }
                    producer.join()
                }
                assertEquals(CaptureOutcome.Delivered(expected.size.toLong()),mic.state.value.outcome)
            }
            assertContentEquals(expected,actual)
            assertEquals(at,expected.size)
            assertEquals(frames.toLong(),ring.consumedFrames)
        }
    }

}
