package io.github.ictimon.tinyasr.internal.lifecycle

import kotlinx.coroutines.CompletableDeferred
import io.github.ictimon.tinyasr.internal.transport.*

/** Deterministic barriers, no clock/sleeps or actual backend. */
internal class Barrier {
    val entered = CompletableDeferred<Unit>()
    val release = CompletableDeferred<Unit>()
    suspend fun waitHere() { entered.complete(Unit); release.await() }
}

internal class ControlledSession(
    override val mode: TransportMode = TransportMode.LIVE,
) : TransportSession {
    val trace = mutableListOf<String>()
    var pushBarrier: Barrier? = null
    var pushCallback: (suspend () -> Unit)? = null
    var closeCallback: (suspend () -> Unit)? = null
    var nextBarrier: Barrier? = null
    var finishBarrier: Barrier? = null
    var closeBarrier: Barrier? = null
    var pushFailure: Throwable? = null
    var nextFailure: Throwable? = null
    var finishFailure: Throwable? = null
    var closeFailure: Throwable? = null
    val reads = ArrayDeque<TransportRead>()
    private var active = false
    private var freed = false

    private suspend fun <T> call(name: String, barrier: Barrier?, failure: Throwable?, body: suspend () -> T): T {
        check(!freed) { "use after free" }
        check(!active) { "overlapping native calls" }
        active = true
        trace.add("$name:start")
        try {
            barrier?.waitHere()
            failure?.let { throw it }
            return body()
        } finally {
            trace.add("$name:end")
            active = false
        }
    }

    override suspend fun push(pcm: FloatArray) =
        call("push", pushBarrier, pushFailure) { pushCallback?.invoke(); Unit }
    override suspend fun next(): TransportRead =
        call("next", nextBarrier, nextFailure) { reads.removeFirst() }
    override suspend fun finish() =
        call("finish", finishBarrier, finishFailure) { Unit }
    override suspend fun close() {
        // Once attempted, no second call, even if release reports failure.
        try { call("close", closeBarrier, closeFailure) { closeCallback?.invoke(); Unit } }
        finally { freed = true }
    }
}

internal class ControlledTransport(supplied: List<ControlledSession>) : RecognitionTransport {
    private val supplied = ArrayDeque(supplied)
    val trace = mutableListOf<String>()
    var createBarrier: Barrier? = null
    var createFailure: Throwable? = null
    override suspend fun info(): TransportInfo = error("not exercised")
    override suspend fun detectLanguage(pcm: FloatArray,candidates: List<String>): TransportLidResult =
        error("not exercised")
    override suspend fun create(request: TransportRequest): TransportSession {
        trace.add("create:start")
        try {
            createBarrier?.waitHere()
            createFailure?.let { throw it }
            return supplied.removeFirst()
        } finally { trace.add("create:end") }
    }
}
