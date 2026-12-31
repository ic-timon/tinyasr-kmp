package io.github.ictimon.tinyasr.internal.transport

import io.github.ictimon.tinyasr.RecognitionContext
import io.github.ictimon.tinyasr.internal.events.NativeEvent
import io.github.ictimon.tinyasr.internal.events.TimedUnit

/** Internal boundary, not the SDK facade. Platform implementations are later gates. */
internal enum class TransportMode { FILE, LIVE }

internal data class TransportInfo(
    val abiVersion: Int,
    val languages: List<String>,
    val preferredChunkFramesByLanguage: Map<String, Int>,
    val maxPushFrames: Int,
    val supportsLid: Boolean,
)

/** Exactly one resolved language; model choice/cache is above this boundary. */
internal data class TransportRequest(
    val mode: TransportMode,
    val language: String,
    val beamWidth: Int? = null,
    val context: RecognitionContext? = null,
)

/** No raw native handles or borrowed/native-backed buffers cross this seam.
 *  Empty packets are valid, NOT a drain marker or no-speech decision.
 */
internal sealed interface TransportRead {
    data class LiveEvents(val events: List<NativeEvent>) : TransportRead
    data class FileUnits(val units: List<TimedUnit>) : TransportRead

    /** Native has no output available now and still accepts input. */
    data object AwaitingInput : TransportRead

    /** Normal finish was requested and all pending output was consumed.
     *  This is transport EOF, not a recognition NO_SPEECH classification.
     */
    data object Drained : TransportRead
}

/** Native LID rc=0 is ambiguous: no speech in the examined input OR
 *  unsupported candidates. Higher-level EOF/coverage policy decides.
 */
internal sealed interface TransportLidResult {
    data class Candidate(val language: String, val probability: Float) : TransportLidResult
    data object NoDecision : TransportLidResult
}

internal enum class TransportOperation { INFO, CREATE, PUSH, NEXT, FINISH, CLOSE, DETECT_LANGUAGE }
internal enum class TransportFailureKind { UNSUPPORTED, BACKEND, INVALID_REQUEST, PROTOCOL, RESOURCE_LIMIT }

/** Internal diagnostic categories; stable public error taxonomy remains a later gate. */
internal class TransportFailure(
    val operation: TransportOperation,
    val kind: TransportFailureKind,
    message: String,
) : Exception(message)

/**
 * A transport may complete synchronously (direct C) or suspend (Worker).
 * Info contains owned capability values; chunk hint is model/language-specific
 * (C chunk_ms * 16 at 16 kHz), not one universal frame size.
 * Calls are single-owner/serialized by caller; lifecycle/races/cancellation
 * policy belongs to G1-05, not this contract. No implicit download/device.
 */
internal interface RecognitionTransport {
    suspend fun info(): TransportInfo
    suspend fun create(request: TransportRequest): TransportSession

    /** Candidate list ordered as passed to LID. PCM owned by caller; no retained alias. */
    suspend fun detectLanguage(pcm: FloatArray, candidates: List<String>): TransportLidResult
}

internal interface TransportSession {
    val mode: TransportMode

    /**
     * Push a bounded block of sample frames. The caller may reuse its array
     * after return; transport consumes or copies first. No PCM resampling,
     * finite/range/continuity pipeline here (#11). Drain next() until
     * AwaitingInput before pushing again; no unbounded transport queue.
     */
    suspend fun push(pcm: FloatArray)

    /**
     * Live C push/finish each returns a borrowed JSON event array; adapter
     * captures one owned parsed packet before another C call. A second next
     * while no packet pending yields AwaitingInput or Drained after finish.
     * File C push is void; next reads one array at a time until native NULL.
     * NULL before finish => AwaitingInput, after finish => Drained.
     */
    suspend fun next(): TransportRead

    /** Signal normal finish, do not discard pending tail; next until Drained. */
    suspend fun finish()

    /** Release native resource; not normal finish and not a success signal.
     *  Caller ensures serialized cleanup; repeated/racing close in G1-05.
     */
    suspend fun close()
}
