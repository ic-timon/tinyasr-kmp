import top.aporia.tinyasr.*
import kotlinx.coroutines.flow.last

suspend fun smoke(root: String, pcm: FloatArray) {
    val models = "$root/models-粵語🙂"
    val config = TinyAsrConfig(listOf(ModelAsset("asr", "$models/en-es-it-pt.tzf"), ModelAsset("vad", "$models/silero_vad.onnx")))
    val arch = checkNotNull(System.getenv("TINYASR_EXPECTED_ARCH"))
    check(System.getProperty("os.arch") in if (arch == "arm64") setOf("aarch64", "arm64") else setOf("amd64", "x86_64"))
    if (System.getenv("TINYASR_WRONG_ARCH") == "1") {
        try {
            openTinyAsr(config)
            error("wrong architecture was admitted")
        } catch (failure: AsrException.Unsupported) {
            check(failure.message == "packaged JNI runtime architecture/header mismatch")
            println("PASS Linux wrong architecture rejected before load")
            return
        }
    }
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
    println("PASS Linux $arch ordinary ABI10 FILE LIVE CLOSE")
}
