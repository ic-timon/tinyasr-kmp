import io.github.ictimon.tinyasr.*
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.*

private const val PIN = "0b8ad96c026b90e3d47e20fa2b3d7b0c87a68239"
private fun words(units: List<TimedText>) = units.filterNot { it.text == "\n" || it.text == "\n\n" }

private suspend fun verifyInvalidContext(asr: TinyAsr, silence: FloatArray) {
    // Invalid context must not claim PCM, even Auto no-speech.
    var starts = 0
    val once = PcmSource.singleUse(flow { starts++; emit(PcmChunk.copyOf(0, silence)) })
    check(runCatching { asr.transcribe(once, Language.auto(), TranscriptionOptions(context = RecognitionContext(score = Float.NaN))) }.exceptionOrNull() is AsrException.InvalidInput)
    check(runCatching { asr.transcribeChunks(once, Language.auto(), TranscriptionOptions(context = RecognitionContext(title = "x\u0000"))).toList() }.exceptionOrNull() is AsrException.InvalidInput)
    check(runCatching { asr.recognize(once, Language.auto(), StreamingOptions(context = RecognitionContext(title = "粵".repeat(1366)))).toList() }.exceptionOrNull() is AsrException.InvalidInput)
    check(starts == 0)
    check(asr.transcribe(once, Language.auto()).completion == Completion.NO_SPEECH && starts == 1)
}

fun main(args: Array<String>) = runBlocking {
    require(args.size == 2)
    val store = ModelStore(args[0])
    val root = args[1]
    val models = "$root/models-粵語🙂"
    val kinds = listOf("en", "es", "it", "pt").map(::LanguageCode)
    val files = listOf(
        ModelFile("asr", 36923569, "93d31b5893148bc52012611ad0075fd84d1b51eee5b32bac8fca39fa1c8afdf3"),
        ModelFile("vad", 2204103, "f6f4407b41e05e277e7f5cfd9b9ae957b1dfe763c6076a934734c0b448e09b31"),
        ModelFile("lid", 4443098, "fd4535843d26625a3267b5ca269e145007c62188da718672930bb409653e64bc")
    )
    val inputs = mapOf(
        "asr" to ModelInput.LocalFile("$models/en-es-it-pt.tzf"),
        "vad" to ModelInput.LocalFile("$models/silero_vad.onnx"),
        "lid" to ModelInput.LocalFile("$models/tinylid.bin"),
    )
    val plain = store.install(ModelManifest("$PIN-plain", kinds, files), inputs, "$PIN-plain")
    val formatted = store.install(
        ModelManifest("$PIN-paragraph", kinds, files +
            ModelFile("paragraph", 809036, "0a1d94dd4580a67ba3a38946ff66681e2640bf02e411604410a12b6103896ac9")),
        inputs + ("paragraph" to ModelInput.LocalFile("$models/tinypar.tpar")), "$PIN-paragraph",
    )
    val english = pcmFile("$root/pcm/en.f32le")
    val silence = pcmFile("$root/pcm/silence.f32le")
    val repeated = (english + silence) + (english + silence) + (english + silence) + english
    val context = RecognitionContext(title = "Three people", description = "Car accident", caption = "Threelandia", score = 6f)
    val clear = RecognitionContext(title = "", description = "", caption = "", score = -1f)
    var plainFile = emptyList<TimedText>()
    var plainLive = emptyList<RecognitionUpdate>()

    withTinyAsr(plain) { asr ->
        verifyInvalidContext(asr, silence)
        suspend fun file(options: TranscriptionOptions = TranscriptionOptions()) =
            asr.transcribe(PcmSource.fromSamples(english), Language.English, options)
        val direct = file()
        check(direct.completion == Completion.SPEECH && direct.units.size == 17)
        val biased = file(TranscriptionOptions(context = context))
        check(biased.completion == Completion.SPEECH && biased.units != direct.units)
        check(file(TranscriptionOptions(context = clear)).units == direct.units)
        check(file().units == direct.units)
        val auto = asr.transcribe(PcmSource.fromSamples(english), Language.auto(), TranscriptionOptions(context = context))
        check(auto.units == biased.units)
        println("Context FILE set/clear: baseline=${direct.units.size}, biased=${biased.units.size}, changed=${direct.units != biased.units}, cleared exact")
        suspend fun live(options: StreamingOptions = StreamingOptions(), pcm: FloatArray = english) =
            asr.recognize(PcmSource.fromSamples(pcm), Language.English, options).toList()
        val baseline = live().last()
        val biasedLive = live(StreamingOptions(context = context)).last()
        check(biasedLive.completion == Completion.SPEECH && biasedLive.confirmed != baseline.confirmed)
        check(live(StreamingOptions(context = clear)).last().confirmed == baseline.confirmed)
        check(live().last().confirmed == baseline.confirmed)
        println("Context LIVE set/clear: changed=${baseline.confirmed != biasedLive.confirmed}, cleared exact")
        plainFile = asr.transcribe(PcmSource.fromSamples(repeated), Language.English).units
        plainLive = live(pcm = repeated)
    }

    withTinyAsr(listOf(formatted)) { asr ->
        verifyInvalidContext(asr, silence)
        val actual = asr.transcribe(PcmSource.fromSamples(repeated), Language.English)
        val live = asr.recognize(PcmSource.fromSamples(repeated), Language.English).toList()
        check(actual.completion == Completion.SPEECH && live.last().completion == Completion.SPEECH)
        check(words(actual.units) == words(plainFile))
        check(words(live.last().confirmed) == words(plainLive.last().confirmed))
        check(live.zipWithNext().all { (a,b) -> a.revision < b.revision })
        val eou = live.flatMap { it.endOfUtterances }
        val plainEou = plainLive.flatMap { it.endOfUtterances }
        check(eou.isNotEmpty() && eou == plainEou)
        check(live.count { it.completion != null } == 1 && plainLive.count { it.completion != null } == 1)
        println("TinyPar FILE units=${actual.units.size}; LIVE units=${live.last().confirmed.size}, EOU=${eou.size}; plain EOU=${plainEou.size}; timed raw words unchanged")
    }
    println("PASS context set/clear, optional TinyPar, EOU and preclaim validation")
}
