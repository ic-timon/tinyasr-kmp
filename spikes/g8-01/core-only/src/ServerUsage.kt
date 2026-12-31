package io.github.ictimon.tinyasr.core.consumer.proposal
import io.github.ictimon.tinyasr.proposal.*

/** No audio contract dependency, no host/device/permission parameter. */
suspend fun transcribeSuppliedPcm(config: TinyAsrConfig, pcm: FloatArray): Transcript =
    withTinyAsr(config) { it.transcribe(PcmSource.fromSamples(pcm), Language.English) }
