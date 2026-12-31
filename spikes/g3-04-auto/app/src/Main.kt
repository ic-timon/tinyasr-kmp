import io.github.ictimon.tinyasr.*
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.*

private const val PIN = "0b8ad96c026b90e3d47e20fa2b3d7b0c87a68239"
private val vad = ModelFile("vad", 2204103, "f6f4407b41e05e277e7f5cfd9b9ae957b1dfe763c6076a934734c0b448e09b31")

private suspend fun verifyInvalidOptions(asr: TinyAsr, silence: FloatArray) {
    for (language in listOf(Language.English, Language.auto(),
        Language.auto(LanguageDetectionOptions(listOf(LanguageCode("yue")))))) {
        var starts = 0
        val source = PcmSource.singleUse(flow {
            starts++
            emit(PcmChunk.copyOf(0, silence))
        })
        check(runCatching { asr.transcribe(source, language, TranscriptionOptions(-1)) }.exceptionOrNull() is AsrException.InvalidInput)
        check(runCatching { asr.transcribeChunks(source, language, TranscriptionOptions(65)).toList() }.exceptionOrNull() is AsrException.InvalidInput)
        check(runCatching { asr.recognize(source, language, StreamingOptions(65)).toList() }.exceptionOrNull() is AsrException.InvalidInput)
        check(starts == 0)
        check(asr.transcribe(source, Language.auto()).completion == Completion.NO_SPEECH)
        check(starts == 1)
    }
}

fun main(args: Array<String>) = runBlocking {
    require(args.size == 2)
    val store = ModelStore(args[0])
    val root = args[1]
    val models = "$root/models-粵語🙂"
    val enManifest = ModelManifest("$PIN-en-lid", listOf("en", "es", "it", "pt").map(::LanguageCode), listOf(
        ModelFile("asr", 36923569, "93d31b5893148bc52012611ad0075fd84d1b51eee5b32bac8fca39fa1c8afdf3"),
        vad, ModelFile("lid", 4443098, "fd4535843d26625a3267b5ca269e145007c62188da718672930bb409653e64bc")
    ))
    val zhManifest = ModelManifest("$PIN-zh", listOf("zh-Hans", "zh-Hant").map(::LanguageCode), listOf(
        ModelFile("asr", 49852403, "77e634e6b16298862169df056b9f279dc9d4fd13f982eccc4f690c86a35e1bdd"), vad
    ))
    val en = store.install(enManifest, mapOf(
        "asr" to ModelInput.LocalFile("$models/en-es-it-pt.tzf"),
        "vad" to ModelInput.LocalFile("$models/silero_vad.onnx"),
        "lid" to ModelInput.LocalFile("$models/tinylid.bin"),
    ), enManifest.revision)
    val zh = store.install(zhManifest, mapOf(
        "asr" to ModelInput.LocalFile("$models/zh.tzf"),
        "vad" to ModelInput.LocalFile("$models/silero_vad.onnx"),
    ), zhManifest.revision)
    val english = pcmFile("$root/pcm/en.f32le")
    val mandarin = pcmFile("$root/pcm/zh.f32le")
    val silence = pcmFile("$root/pcm/silence.f32le")
    val candidates = listOf(LanguageCode("en"), LanguageCode("zh-Hans"), LanguageCode("zh-Hant"))
    val auto = Language.auto(LanguageDetectionOptions(candidates))
    check(runCatching { openTinyAsr(listOf(en, en)) }.exceptionOrNull() is AsrException.ModelUnavailable)

    // Existing single-pack entry point retains same result shape.
    withTinyAsr(en) { asr ->
        verifyInvalidOptions(asr, silence)
        val direct = asr.transcribe(PcmSource.fromSamples(english), Language.English)
        val result = asr.transcribe(PcmSource.fromSamples(english), Language.auto())
        check(result.units == direct.units && result.language?.value == "en")
        check(result.languageDetection is LanguageDetection.Detected)
    }

    withTinyAsr(listOf(en, zh)) { asr ->
        verifyInvalidOptions(asr, silence)
        check(asr.capabilities.availableLanguages == (enManifest.languages + zhManifest.languages).toSet())
        check(asr.capabilities.supportsLanguageDetection)
        var starts = 0
        fun once(samples: FloatArray) = PcmSource.singleUse(flow {
            starts++
            var offset = 0
            while (offset < samples.size) {
                val end = minOf(samples.size, offset + 60000)
                emit(PcmChunk.copyOf(offset.toLong(), samples.copyOfRange(offset, end)))
                offset = end
            }
        })
        val explicitEn = asr.transcribe(PcmSource.fromSamples(english), Language.English)
        val one = once(english)
        val autoEn = asr.transcribe(one, auto)
        check(starts == 1 && autoEn.units == explicitEn.units && autoEn.language?.value == "en")
        check(autoEn.languageDetection is LanguageDetection.Detected)
        check(runCatching { asr.transcribe(one, auto) }.exceptionOrNull() is AsrException.InputConsumed)
        val explicitZh = asr.transcribe(PcmSource.fromSamples(mandarin), Language.MandarinSimplified)
        val autoZh = asr.transcribe(once(mandarin), auto)
        check(autoZh.units == explicitZh.units && autoZh.language?.value == "zh-Hans")
        check(autoZh.languageDetection is LanguageDetection.Detected)
        println("Auto selected en ${autoEn.units.size} FILE units; zh-Hans other pack ${autoZh.units.size} FILE units")

        val chunks = asr.transcribeChunks(once(mandarin), auto).toList()
        check(chunks.filterIsInstance<TranscriptChunk.Text>().flatMap { it.units } == explicitZh.units)
        val completed = chunks.last() as TranscriptChunk.Completed
        check(completed.language?.value == "zh-Hans" && completed.languageDetection is LanguageDetection.Detected)
        val explicitLive = asr.recognize(PcmSource.fromSamples(mandarin), Language.MandarinSimplified).last()
        val actualLive = asr.recognize(once(mandarin), auto).toList()
        check(actualLive.last().confirmed == explicitLive.confirmed && actualLive.last().language?.value == "zh-Hans")
        check(actualLive.all { it.languageDetection is LanguageDetection.Detected })
        check(actualLive.zipWithNext().all { (a,b) -> a.revision < b.revision })

        val high = Language.auto(LanguageDetectionOptions(candidates, 1f))
        val uncertain = runCatching { asr.transcribe(once(english), high) }.exceptionOrNull()
        check(uncertain is AsrException.LanguageUncertain && uncertain.detection.reason == UncertaintyReason.LOW_CONFIDENCE)
        val fallback = Language.auto(LanguageDetectionOptions(candidates, 1f), fallback = LanguageCode("en"))
        val fallbackEn = asr.transcribe(once(english), fallback)
        check(fallbackEn.units == explicitEn.units && fallbackEn.language?.value == "en")
        check(fallbackEn.languageDetection is LanguageDetection.Uncertain)
        val invalid = Language.auto(LanguageDetectionOptions(listOf(LanguageCode("yue"))))
        val notAttempted = once(english)
        val before = starts
        val rejected = runCatching { asr.transcribe(notAttempted, invalid) }.exceptionOrNull()
        check(rejected is AsrException.LanguageUncertain && rejected.detection.reason == UncertaintyReason.NO_SUPPORTED_CANDIDATE)
        check(starts == before)
        check(asr.transcribe(notAttempted, auto).units == explicitEn.units)

        val silentFile = asr.transcribe(once(silence), auto)
        check(silentFile.completion == Completion.NO_SPEECH && silentFile.language == null && silentFile.units.isEmpty())
        check(silentFile.languageDetection is LanguageDetection.NoSpeech)
        val silentLive = asr.recognize(once(silence), auto).toList()
        check(silentLive.size == 1 && silentLive.single().completion == Completion.NO_SPEECH &&
            silentLive.single().language == null && silentLive.single().languageDetection is LanguageDetection.NoSpeech)
        // Eight seconds of synthetic silence then existing English. Fallback
        // must replay the entire bounded prefix and boundary suffix once.
        val long = FloatArray(128000) + english
        val expected = asr.recognize(PcmSource.fromSamples(long), Language.English).last()
        val stopped = runCatching { asr.recognize(once(long), auto).toList() }.exceptionOrNull()
        check(stopped is AsrException.LanguageUncertain && stopped.detection.reason == UncertaintyReason.PREFIX_INCONCLUSIVE)
        val actual = asr.recognize(once(long), Language.auto(LanguageDetectionOptions(candidates), fallback = LanguageCode("en"))).toList()
        check(actual.last().confirmed == expected.confirmed && actual.last().language?.value == "en")
        val prefix = actual.last().languageDetection
        check(prefix == LanguageDetection.Uncertain(UncertaintyReason.PREFIX_INCONCLUSIVE, null, null, 128000))
        println("LIVE fallback exact replay ${actual.last().confirmed.size} units, ${checkNotNull(prefix).examinedFrames} examined frames")
        val entered = CompletableDeferred<Unit>()
        var delivered = false
        val pending = launch {
            asr.recognize(PcmSource.singleUse(flow {
                emit(PcmChunk.copyOf(0, FloatArray(1600)))
                entered.complete(Unit)
                awaitCancellation()
            }), auto).collect { delivered = true }
        }
        withTimeout(10_000) { entered.await() }
        pending.cancelAndJoin()
        check(!delivered)
        check(asr.transcribe(once(english), auto).units == explicitEn.units)
    }
    // External catalog close while an actual selected session is delivering
    // downstream must cancel the scoped collector and await pack cleanup.
    val catalog = openTinyAsr(listOf(en, zh))
    val receiving = CompletableDeferred<Unit>()
    val sibling = launch { awaitCancellation() }
    val active = launch {
        catalog.recognize(PcmSource.fromSamples(english), auto).collect {
            receiving.complete(Unit)
            awaitCancellation()
        }
    }
    try {
        withTimeout(10_000) { receiving.await() }
        catalog.close()
        check(active.isCancelled && sibling.isActive)
        check(runCatching { catalog.transcribe(PcmSource.fromSamples(english), auto) }.exceptionOrNull() is AsrException.Closed)
    } finally { active.cancelAndJoin(); sibling.cancelAndJoin(); catalog.close() }
    println("PASS public Auto FILE/LIVE/chunks multi-pack selection/replay/fallback/no-speech/cancel/close")
    println("PASS invalid beam bounds before PCM claim (single pack/catalog, Exact/Auto/unsupported candidate)")
}
