@file:OptIn(kotlinx.cinterop.ExperimentalForeignApi::class)

import io.github.ictimon.tinyasr.*
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.*
import kotlinx.cinterop.*
import platform.posix.*

private fun pcm(path: String): FloatArray = memScoped {
    val file = fopen(path, "rb") ?: error("fixture is not readable")
    try {
        check(fseek(file, 0, SEEK_END) == 0)
        val count = ftell(file)
        check(count > 0 && count <= 64L * 1024 * 1024 && count % 4 == 0L)
        rewind(file)
        val bytes = ByteArray(count.toInt())
        bytes.usePinned { check(fread(it.addressOf(0), 1uL, count.toULong(), file) == count.toULong()) }
        FloatArray(bytes.size / 4) { i ->
            val j = i * 4
            Float.fromBits((bytes[j].toInt() and 255) or ((bytes[j + 1].toInt() and 255) shl 8) or
                ((bytes[j + 2].toInt() and 255) shl 16) or ((bytes[j + 3].toInt() and 255) shl 24))
        }
    } finally { check(fclose(file) == 0) }
}

fun main() = runBlocking {
    val root = requireNotNull(getenv("TINYASR_PUBLIC_FIXTURES")?.toKString())
    val models = "$root/models-粵語🙂"
    val config = TinyAsrConfig(listOf(
        ModelAsset("asr", "$models/en-es-it-pt.tzf"),
        ModelAsset("vad", "$models/silero_vad.onnx"),
        ModelAsset("paragraph", "$models/tinypar.tpar"),
    ))
    val input = pcm("$root/pcm/en.f32le")
    val language = Language.English
    for (badPath in listOf("relative.tzf", "$root", "$root/missing.tzf")) {
        val bad = config.copy(models = config.models.map { if (it.id == "asr") it.copy(location = badPath) else it })
        check(runCatching { openTinyAsr(bad) }.exceptionOrNull() is AsrException.ModelUnavailable)
    }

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
    println("PASS public Native artifact FILE/LIVE/chunks/cancel/reuse/close/self-close/external-close")
}
