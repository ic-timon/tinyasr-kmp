package io.github.ictimon.tinyasr.proposal

import kotlin.test.*

class LanguageOptionsTest {
    @Test fun preservesPreferredVariantOrderAndSnapshot() {
        val traditional = LanguageCode("zh-Hant")
        val simplified = LanguageCode("zh-Hans")
        val candidates = mutableListOf(traditional, simplified)
        val detection = LanguageDetectionOptions(candidates)
        candidates.reverse()
        assertEquals(listOf(traditional, simplified), detection.candidates)
        assertEquals(traditional, detection.candidates.first())
        val auto = Language.auto(detection, fallback = simplified)
        assertEquals(simplified, auto.fallback)
        assertEquals(traditional, auto.detection.candidates.first())
        assertEquals(simplified, Language.MandarinSimplified.code)
    }

    @Test fun validatesThresholdAndDuplicateCandidates() {
        assertFailsWith<IllegalArgumentException> { LanguageCode("") }
        assertFailsWith<IllegalArgumentException> { LanguageCode("en,zh-Hans") }
        assertFailsWith<IllegalArgumentException> { LanguageDetectionOptions(minimumConfidence = Float.NaN) }
        assertFailsWith<IllegalArgumentException> { LanguageDetectionOptions(minimumConfidence = 1.01f) }
        assertFailsWith<IllegalArgumentException> {
            LanguageDetectionOptions(listOf(LanguageCode("en"), LanguageCode("en")))
        }
    }
}
