package io.github.ictimon.tinyasr.internal.pcm

import kotlinx.coroutines.*
import kotlinx.coroutines.flow.*
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlin.random.Random
import kotlin.test.*
import kotlin.time.Duration.Companion.nanoseconds
import kotlin.time.Duration.Companion.milliseconds
import io.github.ictimon.tinyasr.internal.events.*
import io.github.ictimon.tinyasr.internal.lifecycle.SessionOwner
import io.github.ictimon.tinyasr.internal.transport.*

@OptIn(ExperimentalCoroutinesApi::class)
class PcmIngestionTest {
    private val info = TransportInfo(10, listOf("en", "zh-Hans"), mapOf("en" to 5120, "zh-Hans" to 10240), 16000, true)
    private val request = TransportRequest(TransportMode.FILE, "en")
    private fun signal(n: Int) = FloatArray(n) { ((it % 1001) - 500) / 500f }

    private class Fake : RecognitionTransport {
        val sessions = mutableListOf<Raw>()
        var failPush = false
        var failClose = false
        var onNext: suspend () -> Unit = {}
        var onClose: suspend () -> Unit = {}
        override suspend fun info() = error("unused")
        override suspend fun detectLanguage(pcm: FloatArray, candidates: List<String>): TransportLidResult = error("unused")
        override suspend fun create(request: TransportRequest): TransportSession = Raw(request.mode, failPush, failClose, onNext, onClose).also(sessions::add)
    }
    private class Raw(override val mode: TransportMode, val failPush: Boolean, val failClose: Boolean, val onNext: suspend () -> Unit, val onClose: suspend () -> Unit) : TransportSession {
        val calls = mutableListOf<String>()
        val submitted = mutableListOf<FloatArray>()
        private var pending: TransportRead? = null
        private var finished = false
        private var frames = 0L
        override suspend fun push(pcm: FloatArray) {
            check(!finished && pending == null)
            calls += "push:${pcm.size}"
            if (failPush) throw TransportFailure(TransportOperation.PUSH, TransportFailureKind.BACKEND, "fake push failed")
            submitted += pcm.copyOf()
            val start = frames
            frames += pcm.size
            pending = packet("block", start, frames)
        }
        private fun packet(label: String, start: Long, end: Long): TransportRead {
            val unit = TimedUnit(label, frameTime(start), frameTime(end), start != 0L)
            return if (mode == TransportMode.FILE) TransportRead.FileUnits(listOf(unit))
            else TransportRead.LiveEvents(listOf(NativeEvent.Commit(listOf(unit))))
        }
        override suspend fun next(): TransportRead {
            calls += "next"
            onNext()
            return pending?.also { pending = null } ?: if (finished) TransportRead.Drained else TransportRead.AwaitingInput
        }
        override suspend fun finish() {
            check(!finished && pending == null)
            calls += "finish"
            finished = true
            pending = packet("tail", frames, frames)
        }
        override suspend fun close() {
            calls += "close"
            onClose()
            if (failClose) throw TransportFailure(TransportOperation.CLOSE, TransportFailureKind.BACKEND, "fake close failed")
        }
    }

    private data class Run(val calls: List<String>, val samples: List<List<Float>>, val result: PcmIngestionResult, val packets: List<TransportRead>)
    private suspend fun run(input: PcmInput, req: TransportRequest = request): Run {
        val fake = Fake()
        val owner = SessionOwner(fake)
        val packets = mutableListOf<TransportRead>()
        val result = ingestPcm(owner, req, info, input) { packets += it }
        owner.close()
        val raw = fake.sessions.single()
        return Run(raw.calls, raw.submitted.map { it.toList() }, result, packets)
    }
    private fun partitions(samples: FloatArray, sizes: () -> Int) = PcmInput.replayable {
        flow {
            var i = 0
            while (i < samples.size) {
                val end = i + minOf(sizes(), samples.size - i)
                emit(PcmChunk.copyOf(i.toLong(), samples.copyOfRange(i, end)))
                i = end
            }
        }
    }

    @Test fun randomizedAndMaterializedPartitionsSameScheduleAndTimeBasis() = runTest {
        // Deliberately greater than the per-caller-chunk cap; actual native
        // reference en-repeat is 578560 samples (not copied into this test).
        val samples = signal(70_123)
        for (req in listOf(request, request.copy(mode = TransportMode.LIVE), request.copy(language = "zh-Hans"))) {
            val canonical = run(PcmInput.fromSamples(samples), req)
            val full = samples.size / CANONICAL_PUSH_FRAMES
            val tail = samples.size % CANONICAL_PUSH_FRAMES
            val expected = buildList {
                repeat(full) { add("push:1600"); add("next"); add("next") }
                if (tail != 0) { add("push:$tail"); add("next"); add("next") }
                addAll(listOf("finish", "next", "next", "close"))
            }
            assertEquals(expected, canonical.calls)
            assertEquals(samples.toList(), canonical.samples.flatten())
            assertEquals(samples.size.toLong(), canonical.result.totalFrames)
            assertEquals(full + 2, canonical.packets.size)
            for (seed in 0..4) {
                val random = Random(seed)
                assertEquals(canonical, run(partitions(samples) { random.nextInt(1, 8000) }, req))
            }
            assertEquals(canonical, run(partitions(samples) { 31 }, req))
        }
    }

    @Test fun singleChunkAndExactMultipleNoDuplicateTail() = runTest {
        val pcm = signal(3200)
        val one = run(PcmInput.singleUse(chunks = flowOf(PcmChunk.copyOf(0, pcm))))
        val many = run(partitions(pcm) { 1 })
        assertEquals(one, many)
        assertEquals(listOf("push:1600", "next", "next", "push:1600", "next", "next", "finish", "next", "next", "close"), one.calls)
    }

    @Test fun emptySourceNormalEofButEmptyChunkFails() = runTest {
        assertEquals(listOf("finish", "next", "next", "close"), run(PcmInput.fromSamples(floatArrayOf())).calls)
        assertEquals(0L, run(PcmInput.singleUse(chunks = emptyFlow())).result.totalFrames)
        assertEquals(PcmFailureKind.EMPTY_CHUNK, assertFailsWith<PcmFailure> { PcmChunk.copyOf(0, floatArrayOf()) }.kind)
        val fake = Fake()
        assertFailsWith<PcmFailure> {
            ingestPcm(SessionOwner(fake), request, info, PcmInput.singleUse(chunks = flow {
                emit(PcmChunk.copyOf(0, floatArrayOf()))
            })) {}
        }
        assertEquals(listOf("close"), fake.sessions.single().calls)
    }

    @Test fun snapshotsImmutableAndBoundsChecked() = runTest {
        val a = floatArrayOf(-1f, -0f, 0.5f, 1f)
        val chunk = PcmChunk.copyOf(0, a)
        val input = PcmInput.fromSamples(a)
        a.fill(Float.NaN)
        chunk.copySamples().fill(2f)
        val expected = listOf(-1f, -0f, 0.5f, 1f)
        assertEquals(expected, chunk.copySamples().toList())
        assertEquals(expected, run(input).samples.flatten())
        assertEquals(expected, run(input).samples.flatten())
        for (bad in listOf(Float.NaN, Float.POSITIVE_INFINITY, Float.NEGATIVE_INFINITY, 1.01f, -1.01f)) {
            assertEquals(PcmFailureKind.INVALID_SAMPLE, assertFailsWith<PcmFailure> { PcmChunk.copyOf(0, floatArrayOf(bad)) }.kind)
            assertEquals(PcmFailureKind.INVALID_SAMPLE, assertFailsWith<PcmFailure> { PcmInput.fromSamples(floatArrayOf(bad)) }.kind)
        }
        assertEquals(PcmFailureKind.LIMIT, assertFailsWith<PcmFailure> { PcmChunk.copyOf(0, FloatArray(MAX_PCM_CHUNK_FRAMES + 1)) }.kind)
        assertEquals(MAX_PCM_CHUNK_FRAMES, PcmChunk.copyOf(0, FloatArray(MAX_PCM_CHUNK_FRAMES)).frameCount)
        assertEquals(PcmFailureKind.INVALID_INDEX, assertFailsWith<PcmFailure> { PcmChunk.copyOf(-1, floatArrayOf(0f)) }.kind)
        assertEquals(PcmFailureKind.INVALID_INDEX, assertFailsWith<PcmFailure> { PcmChunk.copyOf(Long.MAX_VALUE, floatArrayOf(0f)) }.kind)
        assertEquals(Long.MAX_VALUE, PcmChunk.copyOf(Long.MAX_VALUE - 1, floatArrayOf(0f)).endFrame)
        assertEquals(62_500.nanoseconds, frameTime(1))
        assertEquals(100.milliseconds, frameTime(1600))
        assertTrue(frameTime(Long.MAX_VALUE).isFinite())
    }

    @Test fun formatAndBackendLimitRejectBeforeNativeCreate() = runTest {
        val fake = Fake()
        var collected = false
        val f = flow<PcmChunk> { collected = true }
        for (format in listOf(PcmFormat(48000, 1), PcmFormat(16000, 2), PcmFormat(0, 0))) {
            assertEquals(PcmFailureKind.INVALID_FORMAT, assertFailsWith<PcmFailure> {
                ingestPcm(SessionOwner(fake), request, info, PcmInput.singleUse(format, f)) {}
            }.kind)
        }
        assertEquals(PcmFailureKind.LIMIT, assertFailsWith<PcmFailure> {
            ingestPcm(SessionOwner(fake), request, info.copy(maxPushFrames = 1599), PcmInput.singleUse(chunks = f)) {}
        }.kind)
        assertFalse(collected)
        assertTrue(fake.sessions.isEmpty())
    }

    @Test fun gapsDuplicatesAndBadChunkDoNotSubmitAnyOfInvalidChunk() = runTest {
        for (first in listOf(0L, 100L, 1701L, Long.MAX_VALUE)) {
            val fake = Fake()
            val input = PcmInput.singleUse(chunks = flow {
                emit(PcmChunk.copyOf(0, signal(1700))) // first full block; 100 buffered
                emit(PcmChunk.copyOf(first, signal(2000)))
            })
            assertEquals(PcmFailureKind.INVALID_INDEX, assertFailsWith<PcmFailure> {
                ingestPcm(SessionOwner(fake), request, info, input) {}
            }.kind)
            val raw = fake.sessions.single()
            assertEquals(listOf("push:1600", "next", "next", "close"), raw.calls)
            assertEquals(signal(1600).toList(), raw.submitted.single().toList())
        }
        val fake = Fake()
        val input = PcmInput.singleUse(chunks = flow {
            emit(PcmChunk.copyOf(0, signal(1700)))
            emit(PcmChunk.copyOf(1700, signal(5000).also { it[it.lastIndex] = Float.NaN }))
        })
        assertEquals(PcmFailureKind.INVALID_SAMPLE, assertFailsWith<PcmFailure> {
            ingestPcm(SessionOwner(fake), request, info, input) {}
        }.kind)
        assertEquals(listOf("push:1600", "next", "next", "close"), fake.sessions.single().calls)
    }

    @Test fun sourceGuardAcrossConcurrentTasksAndCancellation() = runTest {
        val fake = Fake()
        val owner = SessionOwner(fake)
        val waiting = CompletableDeferred<Unit>()
        val input = PcmInput.singleUse(chunks = flow {
            emit(PcmChunk.copyOf(0, signal(11)))
            waiting.complete(Unit)
            awaitCancellation()
        })
        val first = launch { ingestPcm(owner, request, info, input) {} }
        waiting.await()
        suspend fun reject() {
            assertEquals(PcmFailureKind.CONSUMED, assertFailsWith<PcmFailure> { ingestPcm(owner, request, info, input) {} }.kind)
        }
        reject()
        first.cancelAndJoin()
        reject()
        assertEquals(listOf("close"), fake.sessions.single().calls)
        owner.close()
    }

    @Test fun backpressureAndCancelledPacketDeliveryAbortsWithoutFinish() = runTest {
        val fake = Fake()
        val owner = SessionOwner(fake)
        val inPacket = CompletableDeferred<Unit>()
        var secondProduced = false
        val input = PcmInput.singleUse(chunks = flow {
            emit(PcmChunk.copyOf(0, signal(1600)))
            secondProduced = true
            emit(PcmChunk.copyOf(1600, signal(1)))
        })
        val job = launch {
            ingestPcm(owner, request, info, input) {
                inPacket.complete(Unit)
                awaitCancellation()
            }
            fail("cancel must not return a completed result")
        }
        inPacket.await()
        assertFalse(secondProduced)
        job.cancelAndJoin()
        assertFalse(secondProduced)
        assertEquals(listOf("push:1600", "next", "close"), fake.sessions.single().calls)
        owner.close()
    }

    @Test fun upstreamAndTransportAndCleanupFailuresNoSuccess() = runTest {
        val fake = Fake()
        val input = PcmInput.singleUse(chunks = flow {
            emit(PcmChunk.copyOf(0, signal(10)))
            error("producer failure")
        })
        assertFailsWith<IllegalStateException> { ingestPcm(SessionOwner(fake), request, info, input) {} }
        assertEquals(listOf("close"), fake.sessions.single().calls)
        assertEquals(PcmFailureKind.CONSUMED, assertFailsWith<PcmFailure> { ingestPcm(SessionOwner(fake), request, info, input) {} }.kind)
        val pushFailure = Fake().apply { failPush = true }
        assertEquals(TransportOperation.PUSH, assertFailsWith<TransportFailure> {
            ingestPcm(SessionOwner(pushFailure), request, info, PcmInput.fromSamples(signal(1600))) {}
        }.operation)
        assertEquals(listOf("push:1600", "close"), pushFailure.sessions.single().calls)
        val closeFailure = Fake().apply { failClose = true }
        assertEquals(TransportOperation.CLOSE, assertFailsWith<TransportFailure> {
            ingestPcm(SessionOwner(closeFailure), request, info, PcmInput.fromSamples(signal(1))) {}
        }.operation)
        assertEquals(listOf("push:1", "next", "next", "finish", "next", "next", "close"), closeFailure.sessions.single().calls)
    }

    @Test fun swallowingDownstreamFailureCannotTurnItIntoNormalEof() = runTest {
        val fake = Fake()
        val input = PcmInput.singleUse(chunks = flow {
            emit(PcmChunk.copyOf(0, signal(1700)))
            try { emit(PcmChunk.copyOf(0, signal(1))) } catch (_: PcmFailure) { /* broken source */ }
        })
        assertEquals(PcmFailureKind.INVALID_INDEX, assertFailsWith<PcmFailure> {
            ingestPcm(SessionOwner(fake), request, info, input) {}
        }.kind)
        assertEquals(listOf("push:1600", "next", "next", "close"), fake.sessions.single().calls)
        val sinkFailure = Fake()
        val sinkInput = PcmInput.singleUse(chunks = flow {
            try { emit(PcmChunk.copyOf(0, signal(1600))) } catch (_: IllegalStateException) { /* broken source */ }
        })
        assertFailsWith<IllegalStateException> {
            ingestPcm(SessionOwner(sinkFailure), request, info, sinkInput) { error("sink failed") }
        }
        assertEquals(listOf("push:1600", "next", "close"), sinkFailure.sessions.single().calls)
    }

    @Test fun malformedConcurrentEmitPoisonsAccumulatorEvenIfSwallowed() = runTest {
        val inNext = CompletableDeferred<Unit>()
        val releaseNext = CompletableDeferred<Unit>()
        val fake = Fake().apply {
            onNext = {
                inNext.complete(Unit)
                releaseNext.await()
            }
        }
        val owner = SessionOwner(fake)
        var conflict: Throwable? = null
        // Deliberately bypass SafeCollector in this untrusted Flow. First
        // emit is legal (structured coroutineScope), sibling is concurrent.
        val broken = object : Flow<PcmChunk> {
            override suspend fun collect(collector: FlowCollector<PcmChunk>) = coroutineScope {
                val sibling = launch {
                    inNext.await()
                    // Old runner can suspend this second emit on the native
                    // serial mutex, so a separate barrier releaser prevents
                    // a hung mutation test even while Next is shielded.
                    val attempt = async(start = CoroutineStart.UNDISPATCHED) {
                        runCatching { collector.emit(PcmChunk.copyOf(0, signal(1))) }
                    }
                    releaseNext.complete(Unit)
                    conflict = attempt.await().exceptionOrNull()
                }
                // Swallow both errors intentionally; runner must still fail.
                runCatching { collector.emit(PcmChunk.copyOf(0, signal(1600))) }
                sibling.join()
            }
        }
        val failure = assertFailsWith<PcmFailure> {
            ingestPcm(owner, request, info, PcmInput.singleUse(chunks = broken)) {}
        }
        assertEquals(PcmFailureKind.INVALID_FLOW, failure.kind)
        assertIs<PcmFailure>(conflict)
        assertEquals(PcmFailureKind.INVALID_FLOW, (conflict as PcmFailure).kind)
        assertEquals(listOf("push:1600", "next", "close"), fake.sessions.single().calls)
        assertEquals(1600, fake.sessions.single().submitted.single().size)
        owner.close()
    }

    @Test fun replacementJobCannotEmitAfterOwnerCancellation() = runTest {
        val fake = Fake()
        val owner = SessionOwner(fake)
        val replacementReady = CompletableDeferred<Unit>()
        val releaseReplacement = CompletableDeferred<Unit>()
        val attempted = CompletableDeferred<Result<Unit>>()
        val broken = object : Flow<PcmChunk> {
            override suspend fun collect(collector: FlowCollector<PcmChunk>) {
                collector.emit(PcmChunk.copyOf(0, signal(1600)))
                withContext(NonCancellable) {
                    replacementReady.complete(Unit)
                    releaseReplacement.await()
                    attempted.complete(runCatching { collector.emit(PcmChunk.copyOf(1600, signal(1600))) })
                }
            }
        }
        val recognition = launch {
            ingestPcm(owner, request, info, PcmInput.singleUse(chunks = broken)) {}
            fail("cancelled owner must not report success")
        }
        replacementReady.await()
        val close = launch(start = CoroutineStart.UNDISPATCHED) { owner.close() }
        runCurrent()
        assertFalse(close.isCompleted)
        releaseReplacement.complete(Unit)
        val second = attempted.await()
        recognition.join(); close.join()
        assertTrue(second.isFailure)
        assertTrue(recognition.isCancelled)
        assertEquals(listOf("push:1600", "next", "next", "close"), fake.sessions.single().calls)
        assertEquals(1, fake.sessions.single().submitted.size)
    }

    @Test fun replacementContextViolationCannotBeSwallowedBeforeCancellation() = runTest {
        val fake = Fake()
        var emission: Throwable? = null
        val broken = object : Flow<PcmChunk> {
            override suspend fun collect(collector: FlowCollector<PcmChunk>) {
                withContext(NonCancellable) {
                    emission = runCatching { collector.emit(PcmChunk.copyOf(0, signal(1600))) }.exceptionOrNull()
                }
            }
        }
        assertFailsWith<IllegalStateException> {
            ingestPcm(SessionOwner(fake), request, info, PcmInput.singleUse(chunks = broken)) {}
        }
        assertIs<IllegalStateException>(emission)
        assertEquals(listOf("close"), fake.sessions.single().calls)
    }

    @Test fun escapedCollectorEmissionDuringReleasePreventsSuccess() = runTest {
        val captured = CompletableDeferred<FlowCollector<PcmChunk>>()
        val closing = CompletableDeferred<Unit>()
        val release = CompletableDeferred<Unit>()
        val fake = Fake().apply { onClose = { closing.complete(Unit); release.await() } }
        val owner = SessionOwner(fake)
        val broken = object : Flow<PcmChunk> {
            override suspend fun collect(collector: FlowCollector<PcmChunk>) {
                captured.complete(collector)
                // Deliberately return while retaining the collector.
            }
        }
        val recognition = async {
            runCatching { ingestPcm(owner, request, info, PcmInput.singleUse(chunks = broken)) {} }
        }
        closing.await()
        val emission = runCatching { captured.await().emit(PcmChunk.copyOf(0, signal(1))) }
        release.complete(Unit) // release before assertions even on old runner
        val result = recognition.await()
        assertEquals(PcmFailureKind.INVALID_FLOW, assertIs<PcmFailure>(emission.exceptionOrNull()).kind)
        assertEquals(PcmFailureKind.INVALID_FLOW, assertIs<PcmFailure>(result.exceptionOrNull()).kind)
        assertEquals(listOf("finish", "next", "next", "close"), fake.sessions.single().calls)
        owner.close()
    }

    @Test fun compliantChannelFlowFlowOnAndNestedScopePreserveCanonicalCalls() = runTest {
        val pcm = signal(1601)
        val first = PcmChunk.copyOf(0, pcm.copyOfRange(0, 1600))
        val last = PcmChunk.copyOf(1600, pcm.copyOfRange(1600, pcm.size))
        val plain = run(PcmInput.fromSamples(pcm))
        val nested = flow { coroutineScope { emit(first); coroutineScope { emit(last) } } }
        val channel = channelFlow { launch { send(first); send(last) } }
        val switched = flow { emit(first); emit(last) }.flowOn(StandardTestDispatcher(testScheduler))
        for (chunks in listOf(nested, channel, switched)) {
            assertEquals(plain, run(PcmInput.singleUse(chunks = chunks)))
        }
    }

    @Test fun replayableFactoryIndependentConcurrentAttempts() = runTest {
        val fake = Fake()
        val owner = SessionOwner(fake)
        var factories = 0
        val input = PcmInput.replayable {
            factories++
            flowOf(PcmChunk.copyOf(0, signal(17)))
        }
        val results = awaitAll(async { ingestPcm(owner, request, info, input) {} }, async { ingestPcm(owner, request, info, input) {} })
        assertEquals(2, factories)
        assertEquals(listOf(PcmIngestionResult(17), PcmIngestionResult(17)), results)
        assertEquals(2, fake.sessions.size)
        assertEquals(fake.sessions[0].calls, fake.sessions[1].calls)
        assertEquals(fake.sessions[0].submitted.single().toList(), fake.sessions[1].submitted.single().toList())
        owner.close()
    }
}
