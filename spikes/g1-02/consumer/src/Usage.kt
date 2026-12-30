package sample

import tinyasr.proposal.*
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.*

private val zh = Language.Exact(LanguageCode("zh-Hans"))

// 1. One shot; model lookup, session, native JSON are internal.
suspend fun transcribeOnce(config: TinyAsrConfig, pcm: FloatArray): String =
    withTinyAsr(config) { asr -> asr.transcribe(PcmSource.fromSamples(pcm), zh).text }

// 2. UI-ready collection; replacing the snapshot handles native replace.
// The host supplies its Compose/ViewModel callback; no Compose dependency.
suspend fun collectLive(config: TinyAsrConfig, input: AudioInput, render: (RecognitionUpdate) -> Unit) =
    withTinyAsr(config) { asr ->
        val auto = Language.Auto(LanguageDetectionOptions(
            candidates = setOf(LanguageCode("zh-Hans"), LanguageCode("en"), LanguageCode("yue"))))
        asr.recognize(input, auto).collect { render(it) }
    }

// 3. Long-lived instance and shared model cache; separate concurrent tasks.
suspend fun transcribeTwo(config: TinyAsrConfig, a: FloatArray, b: FloatArray): List<Transcript> {
    val asr = openTinyAsr(config)
    try {
        asr.prewarm(LanguageCode("zh-Hans"))
        return coroutineScope {
            listOf(
                async { asr.transcribe(PcmSource.fromSamples(a), zh) },
                async { asr.transcribe(PcmSource.fromSamples(b), zh) },
            ).awaitAll()
        }
    } finally {
        withContext(NonCancellable) { asr.close() }
    }
}

// Optional long recording; incremental bounded writes instead of whole text.
suspend fun writeChunks(config: TinyAsrConfig, source: PcmSource, write: suspend (TranscriptChunk) -> Unit) {
    withTinyAsr(config) { asr -> asr.transcribeChunks(source, zh).collect { write(it) } }
}

// Optional microphone adapter seam. Host supplies already-authorized capture.
// Stop button calls capture.stop(); normal frame completion drains recognition.
// Cancel button cancels the owner job; finally closes capture without fake success.
suspend fun captureAuthorized(config: TinyAsrConfig, capture: CaptureInput, render: (RecognitionUpdate) -> Unit) {
    try { collectLive(config, capture, render) }
    finally { withContext(NonCancellable) { capture.close() } }
}

// Optional language-only task. This uses a fresh input and does not assume a
// one-shot source can be collected again after detection.
suspend fun languageLabel(config: TinyAsrConfig, pcm: FloatArray): String =
    withTinyAsr(config) { asr ->
        when (val result = asr.detectLanguage(PcmSource.fromSamples(pcm))) {
            is LanguageDetection.Detected -> result.language.value
            is LanguageDetection.Uncertain -> "Choose language"
            LanguageDetection.NoSpeech -> "No speech"
        }
    }
