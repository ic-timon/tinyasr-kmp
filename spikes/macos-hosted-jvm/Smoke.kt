import top.aporia.tinyasr.*
import kotlinx.coroutines.flow.last

suspend fun smoke(root: String, pcm: FloatArray) {
    check(System.getProperty("os.name") == "Mac OS X" && System.getProperty("os.arch") in setOf("aarch64","arm64"))
    val models = "$root/models-粵語🙂"
    val config = TinyAsrConfig(listOf(ModelAsset("asr", "$models/en-es-it-pt.tzf"), ModelAsset("vad", "$models/silero_vad.onnx")))
    val asr = openTinyAsr(config)
    try {
        check(asr.capabilities.upstreamApiVersion == 10)
        val file = asr.transcribe(PcmSource.fromSamples(pcm), Language.English)
        val live = asr.recognize(PcmSource.fromSamples(pcm), Language.English).last()
        check(file.completion == Completion.SPEECH && live.completion == Completion.SPEECH)
        check(file.units.size == 17 && live.confirmed.size == 17)
    } finally { asr.close() }
    try {
        asr.transcribe(PcmSource.fromSamples(pcm), Language.English)
        error("closed SDK accepted new task")
    } catch (_: AsrException.Closed) {}
    println("PASS Mac ARM64 ordinary ABI10 FILE17 LIVE17 CLOSE")
}
