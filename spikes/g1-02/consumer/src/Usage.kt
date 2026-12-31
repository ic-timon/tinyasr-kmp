package sample

import io.github.ictimon.tinyasr.proposal.*
import io.github.ictimon.tinyasr.proposal.audio.*
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.*

private val zh = Language.MandarinSimplified

// 1. One shot; model lookup, session, native JSON are internal.
suspend fun transcribeOnce(config: TinyAsrConfig, pcm: FloatArray): String =
    withTinyAsr(config) { asr -> asr.transcribe(PcmSource.fromSamples(pcm), zh).text }

// 2. UI-ready collection; replacing the snapshot handles native replace.
// The host supplies its Compose/ViewModel callback; no Compose dependency.
suspend fun collectLive(config: TinyAsrConfig, input: AudioInput, render: (RecognitionUpdate) -> Unit) =
    withTinyAsr(config) { asr ->
        asr.recognize(input, Language.auto()).collect { render(it) }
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
        asr.close()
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
            is LanguageDetection.NoSpeech -> "No speech"
        }
    }

// Optional scoped capture: host obtains authorization before this call.
// No actual permission/capture implementation in this proposal.
suspend fun captureScoped(
    config: TinyAsrConfig,
    authorizedConfig: AuthorizedMicrophoneConfig,
    render: (RecognitionUpdate) -> Unit,
) = withMicrophone(authorizedConfig) { mic ->
    withTinyAsr(config) { asr ->
        asr.recognize(mic, Language.auto()).collect { render(it) }
    }
}

// Optional explicit preferred spelling and fallback, only if host wants it.
suspend fun preferTraditional(config: TinyAsrConfig, pcm: FloatArray): Transcript =
    withTinyAsr(config) { asr ->
        asr.transcribe(PcmSource.fromSamples(pcm), Language.auto(
            detection = LanguageDetectionOptions(candidates = listOf(
                LanguageCode("zh-Hant"), LanguageCode("zh-Hans"), LanguageCode("en"))),
            fallback = LanguageCode("zh-Hant"),
        ))
    }
