package io.github.ictimon.tinyasr.proposal

import kotlin.test.*

class PcmChunkTest {
    @Test fun snapshotsInputAndOutputCopies() {
        val input = floatArrayOf(0.25f, -0.5f)
        val chunk = PcmChunk.copyOf(5, input)
        input[0] = 1f
        val copy = chunk.copySamples()
        copy[1] = 1f
        assertEquals(5L, chunk.firstFrame)
        assertEquals(2, chunk.frameCount)
        assertContentEquals(floatArrayOf(0.25f, -0.5f), chunk.copySamples())
    }

    @Test fun rejectsInvalidSamplesAndIndex() {
        assertFailsWith<IllegalArgumentException> { PcmChunk.copyOf(-1, floatArrayOf(0f)) }
        assertFailsWith<IllegalArgumentException> { PcmChunk.copyOf(0, floatArrayOf(Float.NaN)) }
        assertFailsWith<IllegalArgumentException> { PcmChunk.copyOf(0, floatArrayOf(1.01f)) }
        assertFailsWith<IllegalArgumentException> { PcmChunk.copyOf(0, floatArrayOf()) }
        assertFailsWith<IllegalArgumentException> { PcmChunk.copyOf(Long.MAX_VALUE, floatArrayOf(0f)) }
    }
}
