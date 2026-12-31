package io.github.ictimon.tinyasr.audio

import kotlinx.coroutines.*
import kotlinx.coroutines.flow.collect
import kotlinx.coroutines.test.*
import io.github.ictimon.tinyasr.PcmChunk
import kotlin.test.*

/** Explicit bounded synthetic staging transaction, not a filesystem. */
private class MemoryWav : WavDestination {
    private val data=ByteArray(65_536)
    var length=0
        private set
    var maxWrite=3
    var writes=0
    var commits=0
    var aborts=0
    var prepared=false
    var beforeWrite:suspend (Long,Int)->Unit = {_,_->}
    var beforeTruncate:suspend ()->Unit = {}
    var beforePrepare:suspend ()->Unit = {}
    var beforeCommit:()->Unit = {}
    var beforeAbort:suspend ()->Unit = {}
    var invalidProgress:Int?=null
    override suspend fun writeAt(position:Long,bytes:ByteArray,offset:Int,count:Int):Int {
        check(!prepared && commits==0 && aborts==0)
        beforeWrite(position,count)
        writes++
        invalidProgress?.let{return it}
        val n=minOf(maxWrite,count)
        check(position>=0 && position+n<=data.size)
        bytes.copyInto(data,position.toInt(),offset,offset+n)
        length=maxOf(length,position.toInt()+n)
        return n
    }
    override suspend fun truncate(length:Long) {
        beforeTruncate()
        check(length in 0L..data.size.toLong())
        this.length=length.toInt()
    }
    override suspend fun prepareCommit() { beforePrepare();prepared=true }
    override fun commit() {
        beforeCommit();check(prepared && aborts==0 && commits==0)
        commits++
    }
    override suspend fun abort() {
        check(commits==0 && aborts==0)
        aborts++;length=0;beforeAbort()
    }
    fun published():ByteArray {check(commits==1 && aborts==0);return data.copyOf(length)}
}

internal suspend fun <T> recordThrough(
    scope:CoroutineScope,destination:WavDestination,
    samples:FloatArray,block:suspend (Microphone)->T,
):T {
    val ring=NativeAudioRing(NativeAudioFormat(16_000,1),maxOf(samples.size,1))
    val backend=MemoryCaptureBackend(ring,scope,chunkFrames=3,readFrames=5)
    return MicrophoneHost(backend).withAuthorization { auth ->
        val config=assertIs<AuthorizationResult.Ready>(auth).config
        withRecordingSink(config,destination) { mic ->
            if(samples.isNotEmpty())assertEquals(OfferResult.Accepted,ring.offer(0,samples,0,samples.size))
            mic.stop()
            block(mic)
        }
    }
}

@OptIn(ExperimentalCoroutinesApi::class)
class WavSinkTest {
    private fun u32(bytes:ByteArray,at:Int):Long =
        (0..3).sumOf{(bytes[at+it].toLong() and 255) shl (8*it)}
    private fun int16(bytes:ByteArray,at:Int):Int =
        ((bytes[at].toInt() and 255) or ((bytes[at+1].toInt() and 255) shl 8)).toShort().toInt()

    @Test fun explicitSinkPartialWritesProduceExactRiffAndPcm16OnlyAfterNormalCapture() = runTest {
        val sink=MemoryWav()
        val samples=floatArrayOf(-1f,-0.5f,0f,0.5f,1f)
        val seen=mutableListOf<Float>()
        recordThrough(this,sink,samples){mic->
            mic.chunks.collect{
                assertEquals(0,sink.commits);assertFalse(sink.prepared)
                seen+=it.copySamples().toList()
            }
            assertEquals(CaptureOutcome.Delivered(5),mic.state.value.outcome)
            assertEquals(0,sink.commits)
        }
        assertEquals(samples.toList(),seen)
        val payload=sink.published()
        assertEquals(54,payload.size)
        assertEquals("RIFF",payload.copyOfRange(0,4).decodeToString())
        assertEquals(46L,u32(payload,4))
        assertEquals("WAVEfmt ",payload.copyOfRange(8,16).decodeToString())
        assertEquals(16L,u32(payload,16))
        assertEquals(1,int16(payload,20));assertEquals(1,int16(payload,22))
        assertEquals(16_000L,u32(payload,24));assertEquals(32_000L,u32(payload,28))
        assertEquals(2,int16(payload,32));assertEquals(16,int16(payload,34))
        assertEquals("data",payload.copyOfRange(36,40).decodeToString())
        assertEquals(10L,u32(payload,40))
        assertEquals(listOf(-32768,-16384,0,16384,32767),(44 until 54 step 2).map{int16(payload,it)})
        assertTrue(sink.writes>10) // repeated partial writes including header
        assertEquals(1,sink.commits);assertEquals(0,sink.aborts)
    }

    @Test fun emptySuccessfulDrainHasValidZeroFrameWav() = runTest {
        val sink=MemoryWav()
        recordThrough(this,sink,FloatArray(0)){mic->mic.chunks.collect{error("unexpected sample")}}
        val bytes=sink.published()
        assertEquals(44,bytes.size);assertEquals(36L,u32(bytes,4));assertEquals(0L,u32(bytes,40))
    }

    @Test fun invalidFrameIndexAndRiffLimitsValidateBeforeWriting() = runTest {
        val sink=MemoryWav();val writer=WavWriter(sink)
        assertFailsWith<IllegalArgumentException>{writer.append(PcmChunk.copyOf(1,floatArrayOf(0f)))}
        assertFailsWith<IllegalArgumentException>{writer.append(PcmChunk.copyOf(0,FloatArray(1601)))}
        assertEquals(0,sink.writes)
        writer.append(PcmChunk.copyOf(0,floatArrayOf(0.25f)))
        val writes=sink.writes
        assertFailsWith<IllegalArgumentException>{writer.append(PcmChunk.copyOf(0,floatArrayOf(0f)))}
        assertEquals(writes,sink.writes)
        val top=WavWriter.header(WavWriter.MAX_FRAMES)
        assertEquals(0xffff_fffeL,u32(top,4))
        assertEquals(WavWriter.MAX_FRAMES*2,u32(top,40))
        assertFailsWith<IllegalArgumentException>{WavWriter.header(WavWriter.MAX_FRAMES+1)}
        assertFailsWith<IllegalArgumentException>{WavWriter.header(-1)}
        assertFailsWith<IllegalArgumentException>{WavWriter.quantize(Float.NaN)}
        sink.abort()
    }

    @Test fun dataWriteInterruptionAndZeroProgressAbortStageAndCapture() = runTest {
        for(mode in listOf("disk-full","zero","invalid-count")) {
            val sink=MemoryWav();var capture:Microphone?=null
            when(mode) {
                "disk-full"->sink.beforeWrite={position,_->if(position>44)error("disk full")}
                "zero"->sink.invalidProgress=0
                else->sink.invalidProgress=Int.MAX_VALUE
            }
            assertFailsWith<IllegalStateException> {
                recordThrough(this,sink,floatArrayOf(0.1f,0.2f,0.3f,0.4f)){mic->
                    capture=mic;mic.chunks.collect{}
                }
            }
            assertEquals(CaptureOutcome.Aborted(CaptureFault.ConsumerFailed),capture!!.state.value.outcome)
            assertEquals(CaptureRelease.Released,capture!!.state.value.release)
            assertEquals(0,sink.commits);assertEquals(1,sink.aborts);assertEquals(0,sink.length)
        }
    }

    @Test fun cancellationWhileSinkWriteSuspendedAbortsBothWithoutPublishing() = runTest {
        val sink=MemoryWav();val entered=CompletableDeferred<Unit>();var capture:Microphone?=null
        sink.beforeWrite={_,_->entered.complete(Unit);awaitCancellation()}
        val job=launch {
            recordThrough(this@runTest,sink,floatArrayOf(0.1f,0.2f)){mic->
                capture=mic;mic.chunks.collect{}
            }
        }
        entered.await();job.cancelAndJoin()
        assertEquals(CaptureOutcome.Aborted(CaptureFault.Cancelled),capture!!.state.value.outcome)
        assertEquals(CaptureRelease.Released,capture!!.state.value.release)
        assertEquals(1,sink.aborts);assertEquals(0,sink.commits)
    }

    @Test fun finalHeaderTruncateFlushAndCommitFailureDoNotClaimWavSuccess() = runTest {
        for(mode in listOf("header","truncate","flush","commit")) {
            val sink=MemoryWav();var capture:Microphone?=null
            when(mode) {
                "header"->sink.beforeWrite={position,_->if(position<44)error("header failed")}
                "truncate"->sink.beforeTruncate={error("truncate failed")}
                "flush"->sink.beforePrepare={error("flush failed")}
                else->sink.beforeCommit={error("commit failed")}
            }
            assertFailsWith<IllegalStateException> {
                recordThrough(this,sink,floatArrayOf(0.1f,0.2f)){mic->
                    capture=mic;mic.chunks.collect{}
                }
            }
            // Capture actually drained, but separate explicit WAV transaction
            // failed: error propagated, no published recording.
            assertEquals(CaptureOutcome.Delivered(2),capture!!.state.value.outcome)
            assertEquals(0,sink.commits);assertEquals(1,sink.aborts)
        }
    }

    @Test fun cancellationBeforeCommitAfterCaptureDeliveredStillAbortsWav() = runTest {
        val sink=MemoryWav();val entered=CompletableDeferred<Unit>();var capture:Microphone?=null
        sink.beforePrepare={entered.complete(Unit);awaitCancellation()}
        val task=launch{
            recordThrough(this@runTest,sink,floatArrayOf(0.1f)){mic->
                capture=mic;mic.chunks.collect{}
            }
        }
        entered.await();assertEquals(CaptureOutcome.Delivered(1),capture!!.state.value.outcome)
        task.cancelAndJoin()
        assertEquals(0,sink.commits);assertEquals(1,sink.aborts)
    }

    @Test fun earlyScopeReturnAndAbortErrorDoNotClaimSuccessOrReplacePrimary() = runTest {
        val sink=MemoryWav()
        val primary=assertFailsWith<CaptureException>{
            recordThrough(this,sink,floatArrayOf(0.1f)){_ -> Unit}
        }
        assertEquals(CaptureFault.ClosedBeforeEof,primary.fault)
        assertEquals(1,sink.aborts);assertEquals(0,sink.commits)
        val failing=MemoryWav().apply {
            beforeWrite={_,_->error("primary write")}
            beforeAbort={error("cleanup failed")}
        }
        val failure=assertFailsWith<IllegalStateException>{
            recordThrough(this,failing,floatArrayOf(0.1f)){it.chunks.collect{}}
        }
        assertEquals("primary write",failure.message)
        assertEquals(1,failing.aborts);assertEquals(0,failing.commits)
    }
}
