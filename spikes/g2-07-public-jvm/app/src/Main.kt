import io.github.ictimon.tinyasr.*
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.*
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.file.Files
import java.nio.file.Path

private fun pcm(path: Path): FloatArray {
    val bytes = Files.readAllBytes(path)
    require(bytes.size % 4 == 0)
    val buffer = ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN).asFloatBuffer()
    return FloatArray(buffer.remaining()).also { buffer.get(it) }
}

fun main() = runBlocking {
    val root = Path.of(requireNotNull(System.getenv("TINYASR_PUBLIC_FIXTURES")))
    val models = root.resolve("models-粵語🙂")
    val config = TinyAsrConfig(listOf(
        ModelAsset("asr", models.resolve("en-es-it-pt.tzf").toString()),
        ModelAsset("vad", models.resolve("silero_vad.onnx").toString()),
        ModelAsset("paragraph", models.resolve("tinypar.tpar").toString()),
    ))
    val input = pcm(root.resolve("pcm/en.f32le"))
    val language = Language.English

    // Copyable caller pattern: scope a model and reuse it across tasks.
    val result = withTinyAsr(config) { asr ->
        check(language.code in asr.capabilities.availableLanguages)
        check(asr.capabilities.upstreamApiVersion == 10)
        val file = asr.transcribe(PcmSource.fromSamples(input), language)
        check(file.completion == Completion.SPEECH && file.units.size == 17 && file.text.isNotBlank())
        val updates = asr.recognize(PcmSource.fromSamples(input), language).toList()
        val final = updates.last()
        check(final.completion == Completion.SPEECH && final.confirmed.size == 17 && final.text.isNotBlank())
        check(updates.zipWithNext().all { (a, b) -> a.revision < b.revision })
        val chunks = asr.transcribeChunks(PcmSource.fromSamples(input), language).toList()
        check(chunks.filterIsInstance<TranscriptChunk.Text>().flatMap { it.units } == file.units)
        check(chunks.last() is TranscriptChunk.Completed)
        // The public collection lease includes every downstream callback, even
        // the terminal one. Its close must fail without closing the model.
        var liveCallbacks = 0
        flow { asr.recognize(PcmSource.fromSamples(input), language).collect { emit(it) } }
            .collect { update ->
                coroutineScope {
                    check(runCatching { asr.close() }.exceptionOrNull() is AsrException.Protocol)
                }
                if (update.completion != null) check(liveCallbacks > 0)
                liveCallbacks++
            }
        check(liveCallbacks > 1)
        var chunkTerminal = false
        asr.transcribeChunks(PcmSource.fromSamples(input), language).collect {
            check(runCatching { asr.close() }.exceptionOrNull() is AsrException.Protocol)
            if (it is TranscriptChunk.Completed) chunkTerminal = true
        }
        check(chunkTerminal)
        check(asr.transcribe(PcmSource.fromSamples(input), language).units == file.units)
        val once = PcmSource.singleUse(flowOf(PcmChunk.copyOf(0, input.copyOf(1600))))
        asr.transcribe(once, language)
        check(runCatching { asr.transcribe(once, language) }.exceptionOrNull() is AsrException.InputConsumed)

        val started = CompletableDeferred<Unit>()
        val noEof = PcmSource.singleUse(flow {
            emit(PcmChunk.copyOf(0, input.copyOf(1600)))
            started.complete(Unit)
            awaitCancellation()
        })
        var completed = false
        val collecting = launch {
            asr.recognize(noEof, language).collect { if (it.completion != null) completed = true }
        }
        withTimeout(10_000) { started.await() }
        collecting.cancelAndJoin()
        check(!completed)
        check(asr.transcribe(PcmSource.fromSamples(input), language).units == file.units)
        asr
    }
    check(runCatching { result.transcribe(PcmSource.fromSamples(input), language) }.exceptionOrNull() is AsrException.Closed)
    result.close()
    // External close cancels and waits for a suspended downstream delivery,
    // but does not cancel the unrelated sibling or the caller.
    val owner = openTinyAsr(config)
    val receiving = CompletableDeferred<Unit>()
    val sibling = launch { awaitCancellation() }
    val collector = launch {
        owner.recognize(PcmSource.fromSamples(input), language).collect {
            receiving.complete(Unit)
            awaitCancellation()
        }
    }
    try {
        withTimeout(10_000) { receiving.await() }
        owner.close()
        check(collector.isCancelled && sibling.isActive)
        withTimeout(10_000) { collector.join() }
    } finally {
        collector.cancelAndJoin()
        sibling.cancelAndJoin()
        owner.close()
    }
    println("PASS public JVM artifact FILE/LIVE/chunks/cancel/reuse/close/self-close/external-close")
}
