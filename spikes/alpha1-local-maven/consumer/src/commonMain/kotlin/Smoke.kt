import io.github.ictimon.tinyasr.*
import kotlinx.coroutines.flow.last

suspend fun smoke(root:String, pcm:FloatArray) {
    val models="$root/models-粵語🙂"
    val config=TinyAsrConfig(listOf(ModelAsset("asr","$models/en-es-it-pt.tzf"), ModelAsset("vad","$models/silero_vad.onnx")))
    withTinyAsr(config){asr->
        check(asr.capabilities.upstreamApiVersion==10)
        val file=asr.transcribe(PcmSource.fromSamples(pcm),Language.English)
        val live=asr.recognize(PcmSource.fromSamples(pcm),Language.English).last()
        check(file.completion==Completion.SPEECH && live.completion==Completion.SPEECH)
        check(file.units.size==17 && live.confirmed.size==17)
        println("PASS root-coordinate ABI10 FILE17 LIVE17")
    }
}
