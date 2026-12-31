// PROPOSAL ONLY. Separate spike module; no production implementation or API freeze.
package io.github.ictimon.tinyasr.proposal

import kotlinx.coroutines.flow.Flow
import kotlin.time.Duration
import kotlin.jvm.JvmInline

@JvmInline value class LanguageCode(val value: String) {
    init { require(value.isNotBlank() && value.none { it == ',' || it.isWhitespace() }) }
}

sealed interface Language {
    data class Exact(val code: LanguageCode) : Language
    data class Auto(
        val detection: LanguageDetectionOptions = LanguageDetectionOptions(),
        val fallback: LanguageCode? = null,
    ) : Language
    companion object {
        val MandarinSimplified = exact("zh-Hans")
        val MandarinTraditional = exact("zh-Hant")
        val English = exact("en")
        val Cantonese = exact("yue")
        fun exact(code: String): Exact = Exact(LanguageCode(code))
        fun auto(
            detection: LanguageDetectionOptions = LanguageDetectionOptions(),
            fallback: LanguageCode? = null,
        ): Auto = Auto(detection, fallback)
    }
}

// Candidate order is semantic: native LID returns the first script variant.
class LanguageDetectionOptions(
    candidates: List<LanguageCode> = emptyList(),
    val minimumConfidence: Float = 0.5f,
) {
    val candidates: List<LanguageCode> = candidates.toList()
    init {
        require(minimumConfidence.isFinite() && minimumConfidence in 0f..1f)
        require(this.candidates.distinct().size == this.candidates.size)
    }
}

enum class UncertaintyReason { LOW_CONFIDENCE, PREFIX_INCONCLUSIVE, NO_SUPPORTED_CANDIDATE }

sealed interface LanguageDetection {
    val examinedFrames: Long
    data class Detected(val language: LanguageCode, val confidence: Float, override val examinedFrames: Long) : LanguageDetection
    data class Uncertain(
        val reason: UncertaintyReason,
        val bestCandidate: LanguageCode?,
        val confidence: Float?,
        override val examinedFrames: Long,
    ) : LanguageDetection
    data class NoSpeech(override val examinedFrames: Long) : LanguageDetection
}

data class PcmFormat(val sampleRate: Int = 16_000, val channels: Int = 1)

class PcmChunk private constructor(
    val firstFrame: Long,
    private val samples: FloatArray,
) {
    val frameCount: Int get() = samples.size
    fun copySamples(): FloatArray = samples.copyOf()
    companion object {
        fun copyOf(firstFrame: Long, samples: FloatArray): PcmChunk {
            require(firstFrame >= 0)
            val snapshot = samples.copyOf()
            require(snapshot.isNotEmpty() && snapshot.all { it.isFinite() && it in -1f..1f })
            require(firstFrame <= Long.MAX_VALUE - snapshot.size)
            return PcmChunk(firstFrame, snapshot)
        }
    }
}

interface AudioInput {
    val format: PcmFormat
    val chunks: Flow<PcmChunk>
}

interface PcmSource : AudioInput {
    val replayable: Boolean
    companion object {
        fun fromSamples(samples: FloatArray): PcmSource = proposed()
        fun singleUse(chunks: Flow<PcmChunk>): PcmSource = proposed()
        fun replayable(chunks: () -> Flow<PcmChunk>): PcmSource = proposed()
    }
}

// Logical local asset location, not a platform file handle. Model catalog and
// cache policy details are deliberately not frozen before the model gate.
data class ModelAsset(val id: String, val location: String)
data class TinyAsrConfig(val models: List<ModelAsset>, val modelCacheBytes: Long? = null)
data class AsrCapabilities(
    val availableLanguages: Set<LanguageCode>,
    val supportsStreaming: Boolean,
    val supportsLanguageDetection: Boolean,
    val upstreamApiVersion: Int,
)

data class TranscriptionOptions(val beamWidth: Int? = null)
data class StreamingOptions(val beamWidth: Int? = null)

// One upstream timed unit: char, word, or a larger segment; joinPrevious is
// explicit, not inferred from language. All times refer to source frame zero.
data class TimedText(val text: String, val start: Duration, val end: Duration, val joinPrevious: Boolean)
enum class Completion { SPEECH, NO_SPEECH }
data class Transcript(
    val text: String,
    val units: List<TimedText>,
    val language: LanguageCode?,
    val completion: Completion,
    val languageDetection: LanguageDetection? = null,
)

sealed interface TranscriptChunk {
    data class Text(val units: List<TimedText>) : TranscriptChunk
    data class Completed(
        val language: LanguageCode?,
        val completion: Completion,
        val languageDetection: LanguageDetection? = null,
    ) : TranscriptChunk
}

data class EndOfUtterance(val at: Duration, val probability: Float)

// Read-only snapshots, replaceable even for confirmed text. Implementation
// must use structural sharing/lazy text, not eager copying every update.
interface RecognitionUpdate {
    val revision: Long
    val confirmed: List<TimedText>
    val draft: List<TimedText>
    val text: String
    val language: LanguageCode?
    val languageDetection: LanguageDetection?
    val endOfUtterances: List<EndOfUtterance>
    val completion: Completion? // null until successful finish+drain
}

sealed class AsrException(message: String) : Exception(message) {
    class Closed : AsrException("ASR closed")
    class InputConsumed : AsrException("Input already consumed")
    class InvalidInput(message: String) : AsrException(message)
    class ModelUnavailable(message: String) : AsrException(message)
    class Unsupported(message: String) : AsrException(message)
    class Protocol(message: String) : AsrException(message)
    class LanguageUncertain(val detection: LanguageDetection.Uncertain) : AsrException("Language uncertain")
}

interface TinyAsr {
    val capabilities: AsrCapabilities
    suspend fun transcribe(audio: PcmSource, language: Language, options: TranscriptionOptions = TranscriptionOptions()): Transcript
    fun transcribeChunks(audio: PcmSource, language: Language, options: TranscriptionOptions = TranscriptionOptions()): Flow<TranscriptChunk>
    fun recognize(audio: AudioInput, language: Language, options: StreamingOptions = StreamingOptions()): Flow<RecognitionUpdate>
    suspend fun detectLanguage(audio: PcmSource, options: LanguageDetectionOptions = LanguageDetectionOptions()): LanguageDetection
    suspend fun prewarm(language: LanguageCode)
    suspend fun close()
}

suspend fun openTinyAsr(config: TinyAsrConfig): TinyAsr = proposed()
suspend fun <T> withTinyAsr(config: TinyAsrConfig, block: suspend (TinyAsr) -> T): T = proposed()

private fun proposed(): Nothing = error("G1-02 compile-only API proposal; recognition is not implemented")
