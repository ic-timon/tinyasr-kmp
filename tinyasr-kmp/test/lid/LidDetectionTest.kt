package io.github.ictimon.tinyasr

import kotlinx.coroutines.*
import kotlinx.coroutines.flow.*
import kotlinx.coroutines.test.runTest
import kotlin.test.*
import io.github.ictimon.tinyasr.internal.lifecycle.SessionOwner
import io.github.ictimon.tinyasr.internal.pcm.PcmChunk as InternalChunk
import io.github.ictimon.tinyasr.internal.pcm.PcmInput
import io.github.ictimon.tinyasr.internal.pcm.PcmFailure
import io.github.ictimon.tinyasr.internal.transport.*

class LidDetectionTest {
    private val info = TransportInfo(10, listOf("zh-Hant", "en", "zh-Hans"), emptyMap(), 16_000, true)
    private val classes = listOf("en", "zh", "yue", "ku-Sorani", "other")
    private class Detector(var result: TransportLidResult = TransportLidResult.NoDecision) : RecognitionTransport {
        var calls = 0
        var candidates: List<String> = emptyList()
        var frames = 0
        var input: FloatArray? = null
        var inCall: (suspend () -> Unit)? = null
        override suspend fun info(): TransportInfo = error("not used")
        override suspend fun create(request: TransportRequest): TransportSession = error("LID must not create ASR session")
        override suspend fun detectLanguage(pcm: FloatArray, candidates: List<String>): TransportLidResult {
            calls++; this.candidates = candidates; frames = pcm.size; input = pcm.copyOf()
            inCall?.invoke()
            return result
        }
    }

    @Test fun exactPrefixTailAndEofPolicy() = runTest {
        val detector = Detector()
        val owner = SessionOwner(detector)
        val input = PcmInput.fromSamples(FloatArray(513) { .1f })
        assertEquals(LanguageDetection.NoSpeech(513), detectLid(owner, detector, info, classes, input, LanguageDetectionOptions()))
        assertEquals(1024, detector.frames)
        assertEquals(.1f, detector.input!![512])
        assertTrue(detector.input!!.drop(513).all { it == 0f })
        val chunks = PcmInput.singleUse(chunks = flow {
            var first = 0
            while (first < LID_PREFIX_FRAMES) {
                val n = minOf(65_536, LID_PREFIX_FRAMES - first)
                emit(InternalChunk.copyOf(first.toLong(), FloatArray(n)))
                first += n
            }
            error("horizon must not pull another chunk")
        })
        val result = detectLid(owner, detector, info, classes, chunks, LanguageDetectionOptions())
        assertEquals(LanguageDetection.Uncertain(UncertaintyReason.PREFIX_INCONCLUSIVE, null, null, LID_PREFIX_FRAMES.toLong()), result)
        assertEquals(LID_PREFIX_FRAMES, detector.frames)
        assertFailsWith<PcmFailure> { detectLid(owner, detector, info, classes, chunks, LanguageDetectionOptions()) }
        owner.close()
    }

    @Test fun orderedCandidatesUnknownAndConfigurableThreshold() = runTest {
        val detector = Detector(TransportLidResult.Candidate("zh-Hant", .4f))
        val owner = SessionOwner(detector)
        val input = PcmInput.fromSamples(FloatArray(512))
        val ordered = listOf(LanguageCode("zh-Hant"), LanguageCode("zh-Hans"), LanguageCode("en"), LanguageCode("yue"))
        val low = detectLid(owner, detector, info, classes, input, LanguageDetectionOptions(ordered))
        assertEquals(LanguageDetection.Uncertain(UncertaintyReason.LOW_CONFIDENCE, LanguageCode("zh-Hant"), .4f, 512), low)
        assertEquals(ordered.map { it.value }, detector.candidates)
        assertEquals(LanguageDetection.Detected(LanguageCode("zh-Hant"), .4f, 512),
            detectLid(owner, detector, info, classes, input, LanguageDetectionOptions(ordered, .3f)))
        val once = PcmInput.singleUse(chunks = flowOf(InternalChunk.copyOf(0, FloatArray(512))))
        assertEquals(LanguageDetection.Uncertain(UncertaintyReason.NO_SUPPORTED_CANDIDATE, null, null, 0),
            detectLid(owner, detector, info, classes, once, LanguageDetectionOptions(listOf(LanguageCode("en"), LanguageCode("zz")))))
        assertEquals(2, detector.calls)
        detector.result = TransportLidResult.Candidate("zh-Hans", .9f)
        assertEquals(LanguageDetection.Detected(LanguageCode("zh-Hans"), .9f, 512),
            detectLid(owner, detector, info, classes, once, LanguageDetectionOptions()))
        assertEquals(listOf("en", "zh-Hans", "zh-Hant"), detector.candidates)
        detector.result = TransportLidResult.Candidate("ku-Sorani", .8f)
        assertEquals(LanguageDetection.Detected(LanguageCode("ku-Sorani"), .8f, 512),
            detectLid(owner, detector, info, classes, input, LanguageDetectionOptions(listOf(LanguageCode("ku")))))
        detector.result = TransportLidResult.Candidate("yue", .9f)
        assertFailsWith<AsrException.Protocol> {
            detectLid(owner, detector, info, classes, input, LanguageDetectionOptions(listOf(LanguageCode("en"))))
        }
        owner.close()
    }

    @Test fun closeCancelsOwnedLidLeaseAndWaitsForAdmittedCall() = runTest {
        val detector = Detector(TransportLidResult.Candidate("en", .9f))
        val entered = CompletableDeferred<Unit>()
        val release = CompletableDeferred<Unit>()
        detector.inCall = { entered.complete(Unit); release.await() }
        var disposed = false
        val owner = SessionOwner(detector) { disposed = true }
        val sibling = launch { awaitCancellation() }
        var delivered = false
        val task = launch {
            detectLid(owner, detector, info, classes, PcmInput.fromSamples(FloatArray(512)), LanguageDetectionOptions())
            delivered = true
        }
        entered.await()
        val closing = async(start = CoroutineStart.UNDISPATCHED) { owner.close() }
        assertFalse(disposed)
        assertFalse(closing.isCompleted)
        assertTrue(sibling.isActive)
        release.complete(Unit)
        closing.await()
        task.join()
        assertTrue(task.isCancelled)
        assertFalse(delivered)
        assertTrue(disposed)
        assertEquals(1, detector.calls)
        assertTrue(sibling.isActive)
        sibling.cancelAndJoin()
    }

    @Test fun classTableUsesBoundedModelHeaderAndNativeRename() {
        val values = mutableListOf<Byte>()
        fun u32(n: Int) { repeat(4) { values.add((n ushr (8 * it)).toByte()) } }
        values.addAll("TLID".encodeToByteArray().toList())
        for (n in listOf(1, 80, 384, 6, 1, 3, 32)) u32(n)
        for (code in listOf("zh", "ckb", "en\u0000de")) {
            val bytes = code.encodeToByteArray()
            values.add(bytes.size.toByte()); values.addAll(bytes.toList())
        }
        assertEquals(listOf("zh", "ku-Sorani", "en"), lidClasses(values.toByteArray()))
        assertFailsWith<AsrException.ModelUnavailable> { lidClasses(values.dropLast(1).toByteArray()) }
    }
}
