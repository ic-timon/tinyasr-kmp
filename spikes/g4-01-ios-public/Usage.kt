import io.github.ictimon.tinyasr.*
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.collect

/**
 * Ordinary public iOS SDK consumer. A host supplies a physically resolved
 * private directory, trusted pack manifest, authorized local files and
 * canonical PCM. No mic, permission, network or device-specific code.
 */
suspend fun recognizeLocal(
    privateDirectory: String,
    manifest: ModelManifest,
    inputs: Map<String, ModelInput>,
    pcm: FloatArray,
    render: (String) -> Unit,
): Transcript {
    val store = ModelStore(privateDirectory)
    val installed = try {
        store.open(manifest, expectedRevision = manifest.revision)
    } catch (_: AsrException.ModelMissing) {
        store.install(manifest, inputs, expectedRevision = manifest.revision)
    }
    return withTinyAsr(installed) { asr ->
        val source = PcmSource.fromSamples(pcm)
        val detection = asr.detectLanguage(source, LanguageDetectionOptions(manifest.languages))
        render(detection.toString())
        val language = Language.auto(LanguageDetectionOptions(manifest.languages))
        val context = RecognitionContext(title = "Host supplied speech")
        asr.recognize(source, language, StreamingOptions(context = context)).collect { update ->
            render(update.text)
        }
        asr.transcribeChunks(source, language, TranscriptionOptions(context = context)).collect { chunk ->
            if (chunk is TranscriptChunk.Text) render(chunk.units.joinToString(" ") { it.text })
        }
        asr.transcribe(source, language, TranscriptionOptions(context = context))
    }
}

/** A link-only executable entry. All local source paths and exact identities
 * must be supplied by the future separately authorized host. No hardcoded
 * user paths or model bytes. Do not run the device/simulator binary here. */
fun main(args: Array<String>) = runBlocking {
    require(args.size == 12) {
        "privateDir revision languages(comma-separated) asrPath asrSize asrSHA vadPath vadSize vadSHA lidPath lidSize lidSHA"
    }
    val roles = listOf("asr", "vad", "lid")
    val records = roles.mapIndexed { i, role ->
        ModelFile(role, args[4 + 3 * i].toLong(), args[5 + 3 * i])
    }
    val manifest = ModelManifest(args[1], args[2].split(',').map(::LanguageCode), records)
    val inputs = roles.mapIndexed { i, role -> role to ModelInput.LocalFile(args[3 + 3 * i]) }.toMap()
    val result = recognizeLocal(args[0], manifest, inputs, FloatArray(1600), ::println)
    println(result.completion)
}
