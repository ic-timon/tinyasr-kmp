package top.aporia.tinyasr.core.consumer.proposal
import top.aporia.tinyasr.proposal.*

/** No audio contract dependency, no host/device/permission parameter. */
suspend fun transcribeSuppliedPcm(config: TinyAsrConfig, pcm: FloatArray): Transcript =
    withTinyAsr(config) { it.transcribe(PcmSource.fromSamples(pcm), Language.English) }
