import tinyasr.*
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.*
import kotlin.time.TimeSource

// Pinned publicly licensed English fixture + derived silence/repetition only.
private const val PIN = "0b8ad96c026b90e3d47e20fa2b3d7b0c87a68239"

private fun partition(pcm: FloatArray, sizes: IntArray) = PcmSource.singleUse(flow {
    var offset = 0
    var index = 0
    while (offset < pcm.size) {
        val end = minOf(offset + sizes[index++ % sizes.size], pcm.size)
        emit(PcmChunk.copyOf(offset.toLong(), pcm.copyOfRange(offset, end)))
        offset = end
    }
})

fun main(args: Array<String>) = runBlocking {
    require(args.size == 2)
    val modelRoot = "${args[1]}/models-粵語🙂"
    val manifest = ModelManifest("$PIN-smoke", listOf("en", "es", "it", "pt").map(::LanguageCode), listOf(
        ModelFile("asr", 36923569, "93d31b5893148bc52012611ad0075fd84d1b51eee5b32bac8fca39fa1c8afdf3"),
        ModelFile("vad", 2204103, "f6f4407b41e05e277e7f5cfd9b9ae957b1dfe763c6076a934734c0b448e09b31"),
    ))
    val installed = ModelStore(args[0]).install(manifest, mapOf(
        "asr" to ModelInput.LocalFile("$modelRoot/en-es-it-pt.tzf"),
        "vad" to ModelInput.LocalFile("$modelRoot/silero_vad.onnx"),
    ), manifest.revision)
    val english = pcmFile("${args[1]}/pcm/en.f32le")
    val silence = pcmFile("${args[1]}/pcm/silence.f32le")
    val long = (english + silence) + (english + silence) + (english + silence) + english
    val odd = intArrayOf(1, 511, 1601, 317, 16000, 7)

    var marker = TimeSource.Monotonic.markNow()
    val asr = openTinyAsr(installed)
    println("first_open_ms=${marker.elapsedNow().inWholeMilliseconds}")
    var file: Transcript
    try {
        marker = TimeSource.Monotonic.markNow()
        file = asr.transcribe(PcmSource.fromSamples(english), Language.English)
        println("first_file_ms=${marker.elapsedNow().inWholeMilliseconds}")
        check(file.completion == Completion.SPEECH && file.units.size == 17)

        marker = TimeSource.Monotonic.markNow()
        check(asr.transcribe(partition(english, odd), Language.English).units == file.units)
        println("reuse_file_ms=${marker.elapsedNow().inWholeMilliseconds}")

        suspend fun live(input: PcmSource): List<RecognitionUpdate> {
            val result = asr.recognize(input, Language.English).toList()
            check(result.last().completion != null && result.count { it.completion != null } == 1)
            check(result.zipWithNext().all { (a, b) -> a.revision < b.revision })
            return result
        }
        marker = TimeSource.Monotonic.markNow()
        val liveReference = live(PcmSource.fromSamples(english))
        println("first_live_ms=${marker.elapsedNow().inWholeMilliseconds}")
        marker = TimeSource.Monotonic.markNow()
        val liveRepeat = live(partition(english, odd))
        println("reuse_live_ms=${marker.elapsedNow().inWholeMilliseconds}")
        check(liveReference.last().confirmed.size == 17)
        check(liveRepeat.last().confirmed == liveReference.last().confirmed)

        val expected = asr.transcribe(PcmSource.fromSamples(long), Language.English)
        val chunks = asr.transcribeChunks(partition(long, odd), Language.English).toList()
        check(expected.units.size == 68 && chunks.filterIsInstance<TranscriptChunk.Text>().flatMap { it.units } == expected.units)
        check(chunks.count { it is TranscriptChunk.Completed } == 1)
        check(chunks.last() is TranscriptChunk.Completed)
        val longLive = live(PcmSource.fromSamples(long))
        check(longLive.last().confirmed.size == 68)
        check(live(partition(long, odd)).last().confirmed == longLive.last().confirmed)

        for (pcm in listOf(silence, FloatArray(silence.size * 8))) {
            val noSpeech = asr.transcribe(partition(pcm, odd), Language.English)
            check(noSpeech.completion == Completion.NO_SPEECH && noSpeech.units.isEmpty())
            val emptyLive = live(partition(pcm, odd)).last()
            check(emptyLive.completion == Completion.NO_SPEECH && emptyLive.confirmed.isEmpty())
        }

        // Two structured tasks both enter source collection before either
        // is released; cancellation of one does not cancel the other.
        coroutineScope {
            val entered = CompletableDeferred<Unit>()
            val otherEntered = CompletableDeferred<Unit>()
            val releaseOther = CompletableDeferred<Unit>()
            var cancelledTerminal = false
            val cancelled = launch(Dispatchers.Default) {
                asr.recognize(PcmSource.singleUse(flow {
                    emit(PcmChunk.copyOf(0, english.copyOfRange(0, 1600)))
                    entered.complete(Unit)
                    awaitCancellation()
                }), Language.English).collect { if (it.completion != null) cancelledTerminal = true }
            }
            val independent = async(Dispatchers.Default) {
                asr.transcribe(PcmSource.singleUse(flow {
                    otherEntered.complete(Unit)
                    releaseOther.await()
                    for (offset in english.indices step 16000) {
                        emit(PcmChunk.copyOf(offset.toLong(), english.copyOfRange(offset, minOf(offset + 16000, english.size))))
                    }
                }), Language.English)
            }
            try {
                withTimeout(10_000) { entered.await(); otherEntered.await() }
                cancelled.cancelAndJoin()
                check(!cancelledTerminal && independent.isActive)
                releaseOther.complete(Unit)
                check(withTimeout(10_000) { independent.await() }.units == file.units)
            } finally {
                cancelled.cancelAndJoin()
                independent.cancelAndJoin()
            }
        }
        check(asr.transcribe(PcmSource.fromSamples(english), Language.English).units == file.units)
        println("resident_reused_bytes=${residentBytes()}")
        println("PASS same-mode FILE/LIVE repeat, odd PCM boundaries, long tail 68, silence, concurrent cancellation and reuse")
    } finally { asr.close() }
    marker = TimeSource.Monotonic.markNow()
    withTinyAsr(installed) { reopened ->
        println("repeat_open_ms=${marker.elapsedNow().inWholeMilliseconds}")
        marker = TimeSource.Monotonic.markNow()
        check(reopened.transcribe(PcmSource.fromSamples(english), Language.English).units == file.units)
        println("reopened_file_ms=${marker.elapsedNow().inWholeMilliseconds}")
    }
    println("PASS closed/reopened model")
}
