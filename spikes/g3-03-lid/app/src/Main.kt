import io.github.ictimon.tinyasr.*
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.*

private const val REVISION = "0b8ad96c026b90e3d47e20fa2b3d7b0c87a68239-en-es-it-pt-lid"

fun main(args: Array<String>) = runBlocking {
    require(args.size == 2)
    val store = ModelStore(args[0])
    val fixture = args[1]
    val models = "$fixture/models-粵語🙂"
    val manifest = ModelManifest(REVISION, listOf("en", "es", "it", "pt").map(::LanguageCode), listOf(
        ModelFile("asr", 36923569, "93d31b5893148bc52012611ad0075fd84d1b51eee5b32bac8fca39fa1c8afdf3"),
        ModelFile("vad", 2204103, "f6f4407b41e05e277e7f5cfd9b9ae957b1dfe763c6076a934734c0b448e09b31"),
        ModelFile("lid", 4443098, "fd4535843d26625a3267b5ca269e145007c62188da718672930bb409653e64bc"),
    ))
    val installed = store.install(manifest, mapOf(
        "asr" to ModelInput.LocalFile("$models/en-es-it-pt.tzf"),
        "vad" to ModelInput.LocalFile("$models/silero_vad.onnx"),
        "lid" to ModelInput.LocalFile("$models/tinylid.bin"),
    ), REVISION)
    val samples = listOf("en", "zh", "yue", "silence").associateWith { pcmFile("$fixture/pcm/$it.f32le") }
    val candidates = listOf("zh-Hans", "en", "yue").map(::LanguageCode)
    val options = LanguageDetectionOptions(candidates)

    withTinyAsr(installed) { asr ->
        check(asr.capabilities.supportsLanguageDetection)
        suspend fun detect(id: String, options: LanguageDetectionOptions = LanguageDetectionOptions(candidates)): LanguageDetection {
            val result = asr.detectLanguage(PcmSource.fromSamples(samples.getValue(id)), options)
            check(result.examinedFrames == samples.getValue(id).size.toLong())
            println("$id: $result")
            return result
        }
        val en = detect("en", options)
        check(en is LanguageDetection.Detected && en.language.value == "en" && en.confidence >= .5f)
        val zh = detect("zh", options)
        check(zh is LanguageDetection.Detected && zh.language.value == "zh-Hans")
        val yue = detect("yue", options)
        check(yue is LanguageDetection.Uncertain && yue.reason == UncertaintyReason.LOW_CONFIDENCE
              && yue.bestCandidate?.value == "yue" && checkNotNull(yue.confidence) < .5f)
        val silence = detect("silence", options)
        check(silence is LanguageDetection.NoSpeech)
        // Threshold is configurable, not empirically retuned.
        val yueLower = detect("yue", LanguageDetectionOptions(candidates, .2f))
        check(yueLower is LanguageDetection.Detected && yueLower.language.value == "yue")
        val high = detect("en", LanguageDetectionOptions(candidates, 1f))
        check(high is LanguageDetection.Uncertain && high.reason == UncertaintyReason.LOW_CONFIDENCE)
        val variant = detect("zh", LanguageDetectionOptions(listOf("zh-Hant", "zh-Hans", "en", "yue").map(::LanguageCode)))
        check(variant is LanguageDetection.Detected && variant.language.value == "zh-Hant")
        val default = detect("en", LanguageDetectionOptions())
        check(default is LanguageDetection.Detected && default.language.value == "en")
        val once = PcmSource.singleUse(PcmSource.fromSamples(samples.getValue("en")).chunks)
        val unknown = asr.detectLanguage(once, LanguageDetectionOptions(listOf(LanguageCode("zz"))))
        check(unknown == LanguageDetection.Uncertain(UncertaintyReason.NO_SUPPORTED_CANDIDATE, null, null, 0))
        check(asr.detectLanguage(once, options) is LanguageDetection.Detected)
        check(runCatching { asr.detectLanguage(once, options) }.exceptionOrNull() is AsrException.InputConsumed)
        val prefix = PcmSource.singleUse(flow {
            var first = 0
            while (first < 479744) {
                val n = minOf(65536, 479744 - first)
                emit(PcmChunk.copyOf(first.toLong(), FloatArray(n)))
                first += n
            }
            error("LID must stop without pulling another chunk")
        })
        val bounded = asr.detectLanguage(prefix, options)
        check(bounded == LanguageDetection.Uncertain(UncertaintyReason.PREFIX_INCONCLUSIVE, null, null, 479744))
        println("bounded: $bounded")
        // Cancel while source is still open; model must be reusable.
        val started = CompletableDeferred<Unit>()
        var delivered = false
        val pending = launch {
            asr.detectLanguage(PcmSource.singleUse(flow {
                emit(PcmChunk.copyOf(0, FloatArray(1600)))
                started.complete(Unit)
                awaitCancellation()
            }), options)
            delivered = true
        }
        withTimeout(10_000) { started.await() }
        pending.cancelAndJoin()
        check(!delivered)
        check(asr.detectLanguage(PcmSource.fromSamples(samples.getValue("en")), options) is LanguageDetection.Detected)
        // Existing exact ASR route unchanged; Auto is still unavailable.
        val transcript = asr.transcribe(PcmSource.fromSamples(samples.getValue("en")), Language.English)
        check(transcript.completion == Completion.SPEECH && transcript.text.isNotBlank())
        val auto = asr.transcribe(PcmSource.fromSamples(samples.getValue("en")), Language.auto())
        check(auto.units == transcript.units && auto.languageDetection is LanguageDetection.Detected)
    }
    val owner = openTinyAsr(installed)
    val entered = CompletableDeferred<Unit>()
    val sibling = launch { awaitCancellation() }
    val pending = launch {
        owner.detectLanguage(PcmSource.singleUse(flow {
            emit(PcmChunk.copyOf(0, FloatArray(1600)))
            entered.complete(Unit)
            awaitCancellation()
        }), options)
        error("closed LID must not return success")
    }
    try {
        withTimeout(10_000) { entered.await() }
        owner.close()
        check(pending.isCancelled && sibling.isActive)
        check(runCatching { owner.detectLanguage(PcmSource.fromSamples(samples.getValue("en")), options) }.exceptionOrNull() is AsrException.Closed)
    } finally { pending.cancelAndJoin(); sibling.cancelAndJoin(); owner.close() }

    // Backward-compatible raw explicit model config without optional LID.
    withTinyAsr(TinyAsrConfig(listOf(ModelAsset("asr", "$models/en-es-it-pt.tzf"),
        ModelAsset("vad", "$models/silero_vad.onnx")))) { asr ->
        check(!asr.capabilities.supportsLanguageDetection)
        check(runCatching { asr.detectLanguage(PcmSource.fromSamples(samples.getValue("en")), options) }.exceptionOrNull() is AsrException.Unsupported)
    }
    println("PASS public TinyLID candidates/threshold/no-speech/prefix/cancel/close/exact ASR")
}
