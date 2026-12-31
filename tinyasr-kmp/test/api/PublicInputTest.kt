package io.github.ictimon.tinyasr

import kotlinx.coroutines.flow.*
import kotlinx.coroutines.test.runTest
import kotlin.test.*

class PublicInputTest {
    @Test fun snapshotAndSingleUse() = runTest {
        val values = floatArrayOf(.25f)
        val source = PcmSource.fromSamples(values)
        values[0] = .5f
        val first = source.chunks.single()
        first.copySamples()[0] = -1f
        assertEquals(.25f, source.chunks.single().copySamples()[0])
        val once = PcmSource.singleUse(flowOf(PcmChunk.copyOf(0, values)))
        assertEquals(1, once.chunks.count())
        assertFailsWith<AsrException.InputConsumed> { once.chunks.count() }
    }

    @Test fun ownedInputClaimsTheSameFactoryAndRejectsInvalidProviders() = runTest {
        val factory = PcmSource.singleUse(flowOf(PcmChunk.copyOf(0, floatArrayOf(.25f))))
        fun owned(value: PcmSource, pcmFormat: PcmFormat = PcmFormat()) = object : OwnedAudioInput {
            override val source = value
            override val format = pcmFormat
            override val chunks = source.chunks
        }
        val adapter = owned(factory)
        assertSame(sourceInput(factory), sourceInput(adapter))
        assertFailsWith<AsrException.InvalidInput> { sourceInput(owned(factory, PcmFormat(48000))) }
        assertFailsWith<AsrException.InvalidInput> { sourceInput(owned(PcmSource.fromSamples(floatArrayOf(0f)))) }
        assertEquals(1, adapter.chunks.count())
        assertFailsWith<AsrException.InputConsumed> { factory.chunks.count() }
    }

    @Test fun rejectInvalidConfigBeforeOpeningRuntime() = runTest {
        assertFailsWith<AsrException.ModelUnavailable> { openTinyAsr(TinyAsrConfig(emptyList())) }
        assertFailsWith<AsrException.ModelUnavailable> {
            openTinyAsr(TinyAsrConfig(listOf(ModelAsset("asr", "x"), ModelAsset("asr", "y"))))
        }
        assertFailsWith<AsrException.Unsupported> { openTinyAsr(TinyAsrConfig(emptyList(), 1)) }
        assertFailsWith<AsrException.InvalidInput> { PcmChunk.copyOf(0, floatArrayOf(Float.NaN)) }
    }
}
