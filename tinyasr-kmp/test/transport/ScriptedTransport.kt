package io.github.ictimon.tinyasr.internal.transport

import io.github.ictimon.tinyasr.internal.events.EventLimits
import io.github.ictimon.tinyasr.internal.events.NativeEventParser

/**
 * Test-only strict script. This validates expected calls, not production
 * lifecycle/racing close, scheduling, cancellation, or a recognizer.
 */
internal sealed interface Step {
    data class Push(val pcm: FloatArray) : Step
    /** An owned wire packet (including empty JSON), or actual native NULL. */
    data class Wire(val json: String?, val finishRequested: Boolean = false) : Step
    /** Live adapter no queued packet, distinct from a native NULL. */
    data class LiveEmpty(val finished: Boolean = false) : Step
    data object Finish : Step
    data object Close : Step
    data class Fail(val op: TransportOperation, val kind: TransportFailureKind) : Step
}

internal data class SessionScript(val request: TransportRequest, val steps: List<Step>)
internal data class LidScript(
    val pcm: FloatArray,
    val candidates: List<String>,
    val rc: Int,
    val language: String,
    val probability: Float,
)

internal class ScriptedTransport(
    scripts: List<SessionScript> = emptyList(),
    lidScripts: List<LidScript> = emptyList(),
    limits: EventLimits = EventLimits(),
    private val createFailure: TransportFailureKind? = null,
) : RecognitionTransport {
    private val scripts = ArrayDeque(scripts)
    private val lidScripts = ArrayDeque(lidScripts)
    private val decoding = TransportDecoding(NativeEventParser(limits))
    val sessions = mutableListOf<ScriptedSession>()
    val calls = mutableListOf<TransportOperation>()

    override suspend fun info(): TransportInfo {
        calls.add(TransportOperation.INFO)
        return TransportInfo(
            10, listOf("en", "zh-Hans", "zh-Hant", "yue"),
            mapOf("en" to 5120, "zh-Hans" to 10240, "zh-Hant" to 10240, "yue" to 5120),
            16000, true,
        )
    }

    override suspend fun create(request: TransportRequest): TransportSession {
        calls.add(TransportOperation.CREATE)
        createFailure?.let { throw TransportFailure(TransportOperation.CREATE, it, "scripted create failure") }
        val planned = scripts.removeFirst()
        check(request == planned.request) { "unexpected create request" }
        return ScriptedSession(request.mode, planned.steps, decoding).also(sessions::add)
    }

    override suspend fun detectLanguage(pcm: FloatArray, candidates: List<String>): TransportLidResult {
        calls.add(TransportOperation.DETECT_LANGUAGE)
        val planned = lidScripts.removeFirst()
        check(planned.candidates == candidates)
        check(planned.pcm.contentEquals(pcm))
        return decoding.lid(planned.rc, planned.language, planned.probability)
    }

    fun assertExhausted() {
        check(scripts.isEmpty() && lidScripts.isEmpty())
        sessions.forEach { it.assertExhausted() }
    }
}

internal class ScriptedSession(
    override val mode: TransportMode,
    steps: List<Step>,
    private val decoding: TransportDecoding,
) : TransportSession {
    private val steps = ArrayDeque(steps)
    val copiedPcm = mutableListOf<FloatArray>()
    val calls = mutableListOf<TransportOperation>()
    private fun step(operation: TransportOperation): Step {
        calls.add(operation)
        val step = steps.removeFirst()
        if (step is Step.Fail) {
            check(step.op == operation)
            throw TransportFailure(operation, step.kind, "scripted $operation failure")
        }
        return step
    }
    override suspend fun push(pcm: FloatArray) {
        if (pcm.size > 16000) {
            calls.add(TransportOperation.PUSH)
            throw TransportFailure(TransportOperation.PUSH, TransportFailureKind.RESOURCE_LIMIT, "too many sample frames")
        }
        val push = step(TransportOperation.PUSH) as Step.Push
        check(push.pcm.contentEquals(pcm))
        copiedPcm += pcm.copyOf()
    }
    override suspend fun next(): TransportRead =
        when (val step = step(TransportOperation.NEXT)) {
            is Step.Wire -> decoding.read(mode, step.json, step.finishRequested)
            is Step.LiveEmpty -> {
                check(mode == TransportMode.LIVE)
                if (step.finished) TransportRead.Drained else TransportRead.AwaitingInput
            }
            else -> error("unexpected next step")
        }
    override suspend fun finish() { check(step(TransportOperation.FINISH) == Step.Finish) }
    override suspend fun close() { check(step(TransportOperation.CLOSE) == Step.Close) }
    fun assertExhausted() { check(steps.isEmpty()) }
}
