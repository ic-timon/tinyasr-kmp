package io.github.ictimon.tinyasr.internal.transport

import io.github.ictimon.tinyasr.internal.events.EventProtocolException
import io.github.ictimon.tinyasr.internal.events.NativeEventParser

/**
 * Mapping from owned wire return to typed packet. Native NULL is represented
 * explicitly by nullable owned data. FILE NULL is normal on a valid C file;
 * LIVE native NULL is failure, while no queued live packet is a separate
 * adapter state. Never conflate [] or failure with exhaustion.
 */
internal class TransportDecoding(private val parser: NativeEventParser = NativeEventParser()) {
    fun read(
        mode: TransportMode, json: String?, finishRequested: Boolean,
        operation: TransportOperation = TransportOperation.NEXT,
    ): TransportRead {
        if (json == null) {
            if (mode == TransportMode.LIVE) {
                throw TransportFailure(operation, TransportFailureKind.BACKEND, "native live returned null")
            }
            return if (finishRequested) TransportRead.Drained else TransportRead.AwaitingInput
        }
        return try {
            when (mode) {
                TransportMode.LIVE -> TransportRead.LiveEvents(parser.parse(json))
                TransportMode.FILE -> TransportRead.FileUnits(parser.parseFileUnits(json))
            }
        } catch (e: EventProtocolException) {
            throw TransportFailure(operation, TransportFailureKind.PROTOCOL, e.message ?: "invalid wire payload")
        }
    }

    fun lid(rc: Int, code: String, probability: Float): TransportLidResult = when (rc) {
        0 -> {
            // C output code is empty when not successful. Never decide absence
            // of speech for a full recording from this return alone.
            if (code.isNotEmpty()) invalidLid()
            TransportLidResult.NoDecision
        }
        1 -> {
            if (code.isBlank() || code.any { it == ',' || it.isWhitespace() } ||
                !probability.isFinite() || probability !in 0f..1f
            ) invalidLid()
            TransportLidResult.Candidate(code, probability)
        }
        -1 -> throw TransportFailure(TransportOperation.DETECT_LANGUAGE, TransportFailureKind.BACKEND, "native LID failed")
        else -> invalidLid()
    }

    private fun invalidLid(): Nothing =
        throw TransportFailure(TransportOperation.DETECT_LANGUAGE, TransportFailureKind.PROTOCOL, "invalid LID return")
}
