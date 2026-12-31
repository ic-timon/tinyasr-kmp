package io.github.ictimon.tinyasr.audio

import kotlinx.coroutines.*
import kotlinx.coroutines.test.runTest
import kotlin.test.*

class NativeAudioRingTest {
    @Test fun normalizedDownmixOffsetAndWrapPreserveFrames() {
        val ring=NativeAudioRing(NativeAudioFormat(48_000,2),4)
        assertEquals(OfferResult.Accepted,ring.offer(0,floatArrayOf(9f,1f,-1f,0.5f,0.5f,-1f,-1f),1,3))
        val first=FloatArray(2)
        assertEquals(2,ring.readInto(first));assertContentEquals(floatArrayOf(0f,0.5f),first)
        assertEquals(OfferResult.Accepted,ring.offer(3,floatArrayOf(1f,1f,0.25f,-0.75f,0f,0f),0,3))
        ring.seal();ring.seal()
        assertEquals(OfferResult.Stopped,ring.offer(6,floatArrayOf(0f,0f),0,1))
        val tail=FloatArray(4)
        assertEquals(4,ring.readInto(tail))
        assertContentEquals(floatArrayOf(-1f,1f,-0.25f,0f),tail)
        assertTrue(ring.drained());assertEquals(6L,ring.publishedFrames)
    }

    @Test fun invalidBlockDoesNotPublishAnyPrefixAndFaultIsSticky() {
        for (bad in listOf(Float.NaN,Float.POSITIVE_INFINITY,Float.NEGATIVE_INFINITY,1.01f,-1.01f)) {
            val ring=NativeAudioRing(NativeAudioFormat(44_100,1),8)
            assertEquals(OfferResult.Accepted,ring.offer(0,floatArrayOf(0.1f),0,1))
            assertEquals(OfferResult.InvalidPcm,ring.offer(1,floatArrayOf(0.2f,0.3f,bad),0,3))
            assertEquals(1L,ring.publishedFrames)
            assertEquals(0,ring.readInto(FloatArray(8)))
            ring.abort();ring.seal()
            assertEquals(CaptureFault.InvalidPcm,ring.fault)
            assertEquals(OfferResult.InvalidPcm,ring.offer(1,floatArrayOf(0f),0,1))
        }
    }

    @Test fun indexingRejectsReplayGapBoundsAndOverflow() {
        for (first in listOf(-1L,0L,2L,Long.MAX_VALUE)) {
            val ring=NativeAudioRing(NativeAudioFormat(16_000,1),8)
            assertEquals(OfferResult.Accepted,ring.offer(0,floatArrayOf(0.1f),0,1))
            assertEquals(OfferResult.InvalidPcm,ring.offer(first,floatArrayOf(0.1f),0,1))
            assertEquals(1L,ring.publishedFrames)
        }
        for ((offset,frames) in listOf(-1 to 1,0 to 0,0 to -1,Int.MAX_VALUE to 1,0 to Int.MAX_VALUE,1 to 2)) {
            val ring=NativeAudioRing(NativeAudioFormat(16_000,2),8)
            assertEquals(OfferResult.InvalidPcm,ring.offer(0,floatArrayOf(1f,1f),offset,frames))
            assertEquals(0L,ring.publishedFrames)
        }
        val oversized=NativeAudioRing(NativeAudioFormat(48_000,1),8192)
        assertEquals(OfferResult.InvalidPcm,oversized.offer(0,FloatArray(4097),0,4097))
        assertEquals(0L,oversized.publishedFrames)
        assertFailsWith<IllegalArgumentException>{NativeAudioFormat(22_050,1)}
        assertFailsWith<IllegalArgumentException>{NativeAudioFormat(48_000,0)}
        assertFailsWith<IllegalArgumentException>{NativeAudioRing(NativeAudioFormat(48_000,1),262_145)}
    }

    @Test fun overrunAbortsInsteadOfPartialWriteOrOverwrite() {
        val ring=NativeAudioRing(NativeAudioFormat(16_000,1),4)
        assertEquals(OfferResult.Accepted,ring.offer(0,floatArrayOf(0.1f,0.2f,0.3f),0,3))
        assertEquals(OfferResult.Overrun,ring.offer(3,floatArrayOf(0.4f,0.5f),0,2))
        assertEquals(3L,ring.publishedFrames)
        assertEquals(CaptureFault.Overrun,ring.fault)
        assertEquals(0,ring.readInto(FloatArray(4)))
        ring.abort();ring.seal()
        assertEquals(CaptureFault.Overrun,ring.fault)
        assertFalse(ring.drained())
    }

    @Test fun closeDiscardsPendingDataAndRejectsFutureInput() {
        val ring=NativeAudioRing(NativeAudioFormat(16_000,1),8)
        ring.offer(0,floatArrayOf(0f,0f),0,2)
        ring.abort();ring.abort()
        assertEquals(0,ring.readInto(FloatArray(8)))
        assertEquals(OfferResult.Aborted,ring.offer(2,floatArrayOf(0f),0,1))
        assertFalse(ring.drained())
    }

    @Test fun actualSeparateProducerReaderPublishExactOrderAcrossPartitions() = runTest {
        val total=24_000
        val input=FloatArray(total){ (it%127-63)/64f }
        val actual=FloatArray(total)
        val ring=NativeAudioRing(NativeAudioFormat(48_000,1),total)
        withContext(Dispatchers.Default) {
            withTimeout(10_000) {
                coroutineScope {
                    val ready=CompletableDeferred<Unit>()
                    val producer=async {
                        ready.await()
                        var first=0
                        while(first<total) {
                            val n=minOf(1+(first*17)%103,total-first)
                            assertEquals(OfferResult.Accepted,ring.offer(first.toLong(),input,first,n))
                            first+=n
                            if(first%5==0) yield()
                        }
                        ring.seal()
                    }
                    val reader=async {
                        val buffer=FloatArray(71);var count=0
                        ready.complete(Unit)
                        while(!ring.drained()) {
                            val n=ring.readInto(buffer)
                            assertNull(ring.fault)
                            assertFalse(ring.isAborted)
                            buffer.copyInto(actual,count,0,n);count+=n
                            if(n==0)yield()
                        }
                        assertEquals(total,count)
                    }
                    producer.await();reader.await()
                }
            }
        }
        assertContentEquals(input,actual)
    }
    @Test fun twoProducerAdmissionsAreNeverBothAccepted() = runTest {
        withContext(Dispatchers.Default) {
            repeat(16) {
                val ring=NativeAudioRing(NativeAudioFormat(48_000,1),4096)
                val source=FloatArray(4096){0.3f}
                coroutineScope {
                    val go=CompletableDeferred<Unit>()
                    val a=async {go.await();ring.offer(0,source,0,source.size)}
                    val b=async {go.await();ring.offer(0,source,0,source.size)}
                    go.complete(Unit)
                    val results=listOf(a.await(),b.await())
                    assertTrue(results.count{it==OfferResult.Accepted}<=1)
                    assertTrue(results.contains(OfferResult.InvalidPcm))
                    assertEquals(CaptureFault.InvalidPcm,ring.fault)
                    assertEquals(0,ring.readInto(FloatArray(4)))
                }
            }
        }
    }

    @Test fun actualProducerSealAndAbortRacesNeverPublishPartialSuccess() = runTest {
        withContext(Dispatchers.Default) {
            repeat(16) { attempt ->
                val ring=NativeAudioRing(NativeAudioFormat(44_100,2),4096)
                val src=FloatArray(8192){0.25f}
                val abort=attempt%2==0
                coroutineScope {
                    val go=CompletableDeferred<Unit>()
                    val producer=async { go.await();ring.offer(0,src,0,4096) }
                    val stopper=launch { go.await();if(abort)ring.abort() else ring.seal() }
                    go.complete(Unit)
                    val result=producer.await();stopper.join()
                    assertNull(ring.fault)
                    assertTrue(ring.publishedFrames==0L || ring.publishedFrames==4096L)
                    val tail=FloatArray(4096);val count=ring.readInto(tail)
                    if(abort) {
                        assertTrue(result==OfferResult.Accepted || result==OfferResult.Aborted)
                        assertEquals(0,count);assertFalse(ring.drained())
                    } else {
                        assertTrue(result==OfferResult.Accepted || result==OfferResult.Stopped)
                        assertEquals(if(result==OfferResult.Accepted)4096 else 0,count)
                        assertTrue((0 until count).all{tail[it]==0.25f})
                        assertTrue(ring.drained())
                    }
                }
            }
        }
    }

}
