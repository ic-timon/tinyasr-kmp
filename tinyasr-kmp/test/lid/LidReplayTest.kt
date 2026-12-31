package io.github.ictimon.tinyasr

import kotlinx.coroutines.flow.*
import kotlinx.coroutines.test.runTest
import kotlin.test.*
import io.github.ictimon.tinyasr.internal.pcm.PcmChunk as InternalChunk
import io.github.ictimon.tinyasr.internal.pcm.PcmInput
import io.github.ictimon.tinyasr.internal.pcm.PcmFailure

class LidReplayTest {
    @Test fun contextStrictBoundedUtf8AndFiniteScore() {
        validateContext(null)
        validateContext(RecognitionContext(title = "粵語🙂", score = -1f))
        validateContext(RecognitionContext(title = "x".repeat(4096)))
        for (invalid in listOf(
            RecognitionContext(score = Float.NaN), RecognitionContext(score = Float.POSITIVE_INFINITY),
            RecognitionContext(title = "\u0000"), RecognitionContext(caption = "\ud800"),
            RecognitionContext(description = "粵".repeat(1366)),
            RecognitionContext(title = "x".repeat(4097)),
        )) assertFailsWith<AsrException.InvalidInput> { validateContext(invalid) }
    }

    @Test fun taskBeamWidthBounds() {
        for (valid in listOf(null, 0, 1, 64)) validateBeamWidth(valid)
        for (invalid in listOf(Int.MIN_VALUE, -1, 65, Int.MAX_VALUE))
            assertFailsWith<AsrException.InvalidInput> { validateBeamWidth(invalid) }
    }

    @Test fun exactPrefixBoundaryAndContinuationOnce() = runTest {
        val original = FloatArray(1583) { ((it % 127) - 63) / 64f }
        var starts = 0
        val input = PcmInput.singleUse(chunks = flow {
            starts++
            var offset = 0
            for (n in listOf(513, 700, 370)) {
                emit(InternalChunk.copyOf(offset.toLong(), original.copyOfRange(offset, offset + n)))
                offset += n
            }
        })
        withLidReplay(input, 1024) { prefix, replay ->
            assertEquals(1024, prefix.pcm.size)
            assertEquals(1024L, prefix.examinedFrames)
            assertFalse(prefix.eof)
            assertContentEquals(original.copyOf(1024), prefix.pcm)
            val received = FloatArray(original.size)
            var offset = 0
            replay.claim().collect { chunk ->
                assertEquals(offset.toLong(), chunk.firstFrame)
                chunk.copyInto(received, offset, 0, chunk.frameCount)
                offset += chunk.frameCount
            }
            assertEquals(original.size, offset)
            assertContentEquals(original, received)
            assertFailsWith<PcmFailure> { replay.claim() }
        }
        assertEquals(1, starts)
        assertFailsWith<PcmFailure> { input.claim() }
    }

    @Test fun eofPaddingNeverReplayedAndSelectionVisible() = runTest {
        val original = FloatArray(513) { .2f }
        withLidReplay(PcmInput.fromSamples(original), 1024) { prefix, replay ->
            assertTrue(prefix.eof)
            assertEquals(513L, prefix.examinedFrames)
            assertEquals(1024, prefix.pcm.size)
            assertTrue(prefix.pcm.drop(513).all { it == 0f })
            val chunk = replay.claim().single()
            assertContentEquals(original, chunk.copySamples())
        }
        val available = setOf(LanguageCode("en"))
        val uncertain = LanguageDetection.Uncertain(UncertaintyReason.PREFIX_INCONCLUSIVE, null, null, 1024)
        assertEquals(uncertain, assertFailsWith<AsrException.LanguageUncertain> {
            resolveAuto(uncertain, null, available)
        }.detection)
        val chosen = resolveAuto(uncertain, LanguageCode("en"), available)
        assertEquals(LanguageCode("en"), chosen.code)
        assertEquals(uncertain, chosen.detection)
        assertNull(resolveAuto(LanguageDetection.NoSpeech(513), LanguageCode("en"), available).code)
        val unexpected = LanguageDetection.Detected(LanguageCode("yue"), .9f, 1024)
        val fallback = resolveAuto(unexpected, LanguageCode("en"), available)
        assertEquals(LanguageCode("en"), fallback.code)
        assertEquals(UncertaintyReason.NO_SUPPORTED_CANDIDATE, (fallback.detection as LanguageDetection.Uncertain).reason)
    }
}
