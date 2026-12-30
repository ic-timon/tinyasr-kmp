// PROPOSAL ONLY. Separate spike module; no production implementation or API freeze.
package tinyasr.proposal

import kotlinx.coroutines.flow.Flow
import kotlin.time.Duration
import kotlin.jvm.JvmInline

@JvmInline value class LanguageCode(val value: String)

sealed interface Language {
    data class Exact(val code: LanguageCode) : Language
    data class Auto(val options: LanguageDetectionOptions = LanguageDetectionOptions()) : Language
}

data class LanguageDetectionOptions(
    val candidates: Set<LanguageCode> = emptySet(),
    val minimumConfidence: Float = 0.5f,
    val fallback: LanguageCode? = null,
)

sealed interface LanguageDetection {
    data class Detected(val language: LanguageCode, val confidence: Float) : LanguageDetection
    data class Uncertain(val bestCandidate: LanguageCode?, val confidence: Float?) : LanguageDetection
    data object NoSpeech : LanguageDetection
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
            require(samples.isNotEmpty() && samples.all { it.isFinite() && it in -1f..1f })
            require(firstFrame <= Long.MAX_VALUE - samples.size)
            return PcmChunk(firstFrame, samples.copyOf())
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
    val endOfUtterance: EndOfUtterance?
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

// Optional audio namespace shape only; no microphone implementation.
interface CaptureInput : AudioInput {
    suspend fun stop()
    suspend fun close()
}

private fun proposed(): Nothing = error("G1-02 compile-only API proposal; recognition is not implemented")
