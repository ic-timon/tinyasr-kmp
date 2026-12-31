package io.github.ictimon.tinyasr

import kotlinx.coroutines.flow.Flow
import io.github.ictimon.tinyasr.internal.pcm.PcmChunk as InternalChunk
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

class PcmChunk private constructor(internal val snapshot: InternalChunk) {
    val firstFrame: Long get() = snapshot.firstFrame
    val frameCount: Int get() = snapshot.frameCount
    fun copySamples(): FloatArray = snapshot.copySamples()
    companion object {
        fun copyOf(firstFrame: Long, samples: FloatArray): PcmChunk =
            try { PcmChunk(InternalChunk.copyOf(firstFrame, samples)) }
            catch (e: io.github.ictimon.tinyasr.internal.pcm.PcmFailure) { throw AsrException.InvalidInput(e.message ?: "invalid PCM") }
        internal fun wrap(chunk: InternalChunk) = PcmChunk(chunk)
    }
}

interface AudioInput {
    val format: PcmFormat
    val chunks: Flow<PcmChunk>
}

/** Provisional capture-adapter SPI. Return the same SDK-factory singleUse
 * source for this attempt; direct chunks must consume that same source.
 * Never return a fresh wrapper or a replayable source for a live capture. */
interface OwnedAudioInput : AudioInput {
    val source: PcmSource
}

interface PcmSource : AudioInput {
    val replayable: Boolean
    companion object {
        fun fromSamples(samples: FloatArray): PcmSource = Source.fromSamples(samples)
        fun singleUse(chunks: Flow<PcmChunk>): PcmSource = Source.singleUse(chunks)
        fun replayable(chunks: () -> Flow<PcmChunk>): PcmSource = Source.replayable(chunks)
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

/** Optional task-local upstream context bias. Nothing is retained between tasks.
 * Nonpositive score uses the pinned upstream default; null/all-empty text clears.
 * Fields are bounded to 4096 UTF-8 bytes each.
 */
data class RecognitionContext(
    val title: String? = null,
    val description: String? = null,
    val caption: String? = null,
    val score: Float = 0f,
)
data class TranscriptionOptions(val beamWidth: Int? = null, val context: RecognitionContext? = null)
data class StreamingOptions(val beamWidth: Int? = null, val context: RecognitionContext? = null)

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
    class ModelMissing(message: String) : AsrException(message)
    class ModelCorrupt(message: String) : AsrException(message)
    class ModelRevisionMismatch(message: String) : AsrException(message)
    class Unsupported(message: String) : AsrException(message)
    class Protocol(message: String) : AsrException(message)
    class LanguageUncertain(val detection: LanguageDetection.Uncertain) : AsrException("Language uncertain")
}

interface TinyAsr {
    val capabilities: AsrCapabilities
    suspend fun transcribe(audio: PcmSource, language: Language, options: TranscriptionOptions = TranscriptionOptions()): Transcript
    fun transcribeChunks(audio: PcmSource, language: Language, options: TranscriptionOptions = TranscriptionOptions()): Flow<TranscriptChunk>
    fun recognize(audio: AudioInput, language: Language = Language.auto(), options: StreamingOptions = StreamingOptions()): Flow<RecognitionUpdate>
    suspend fun detectLanguage(audio: PcmSource, options: LanguageDetectionOptions = LanguageDetectionOptions()): LanguageDetection
    suspend fun prewarm(language: LanguageCode)
    suspend fun close()
}
