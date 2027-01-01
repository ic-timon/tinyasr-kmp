import top.aporia.tinyasr.*
import kotlinx.coroutines.flow.last

suspend fun smoke(root: String, pcm: FloatArray) {
    val models = "$root/models-粵語🙂"
    val config = TinyAsrConfig(listOf(ModelAsset("asr", "$models/en-es-it-pt.tzf"), ModelAsset("vad", "$models/silero_vad.onnx")))
    check(System.getProperty("os.name").startsWith("Windows"))
    check(System.getProperty("os.arch") in setOf("amd64", "x86_64"))
    val asr = openTinyAsr(config)
    try {
        check(asr.capabilities.upstreamApiVersion == 10)
        val file = asr.transcribe(PcmSource.fromSamples(pcm), Language.English)
        val live = asr.recognize(PcmSource.fromSamples(pcm), Language.English).last()
        check(file.completion == Completion.SPEECH && live.completion == Completion.SPEECH)
        check(file.units.isNotEmpty() && live.confirmed.isNotEmpty())
    } finally { asr.close() }
    try {
        asr.transcribe(PcmSource.fromSamples(pcm), Language.English)
        error("closed SDK accepted new task")
    } catch (_: AsrException.Closed) {}
    println("PASS Windows x64 ordinary ABI10 FILE LIVE CLOSE")
}
