package io.github.ictimon.tinyasr.internal.lifecycle

import kotlinx.coroutines.*
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import io.github.ictimon.tinyasr.internal.transport.*
import kotlin.coroutines.AbstractCoroutineContextElement
import kotlin.coroutines.CoroutineContext

internal enum class SessionState { READY, RUNNING, FINISHING, FINISHED, FAILED, CLOSING, CLOSED }
internal class LifecycleViolation(message: String) : IllegalStateException(message)

private class NativeOperation(val ancestry: List<ManagedSession>) :
    AbstractCoroutineContextElement(Key) {
    companion object Key : CoroutineContext.Key<NativeOperation>
}

/**
 * Serializes native calls on one resource. A close request wins admission
 * immediately, but waits for any in-flight call before free. No native
 * function is interrupted halfway; a platform bridge must settle its
 * suspended/native call eventually. No public state/API exposed.
 */
internal class ManagedSession(private val native: TransportSession) {
    private val serial = Mutex()
    private val gate = Mutex()
    private val mutableState = MutableStateFlow(SessionState.READY)
    val state: StateFlow<SessionState> = mutableState.asStateFlow()
    val mode: TransportMode = native.mode
    private val released = CompletableDeferred<Result<Unit>>()
    private var awaitingInput = true // guarded by gate

    suspend fun push(pcm: FloatArray) = operation {
        gate.withLock {
            requireState(SessionState.READY, SessionState.RUNNING)
            if (!awaitingInput) throw LifecycleViolation("drain pending input first")
        }
        nativeCall { native.push(pcm) }
        publish {
            awaitingInput = false
            mutableState.value = SessionState.RUNNING
        }
    }

    suspend fun next(): TransportRead = operation {
        val phase = gate.withLock {
            requireState(SessionState.RUNNING, SessionState.FINISHING, SessionState.FINISHED)
            mutableState.value
        }
        if (phase == SessionState.FINISHED) return@operation TransportRead.Drained
        val result = nativeCall { native.next() }
        publish {
            when (result) {
                TransportRead.AwaitingInput -> {
                    if (phase == SessionState.FINISHING) protocol("awaiting input after finish")
                    awaitingInput = true
                }
                TransportRead.Drained -> {
                    if (phase != SessionState.FINISHING) protocol("drained before finish")
                    mutableState.value = SessionState.FINISHED
                }
                is TransportRead.LiveEvents -> if (mode != TransportMode.LIVE) protocol("live packet in file session")
                is TransportRead.FileUnits -> if (mode != TransportMode.FILE) protocol("file packet in live session")
            }
        }
        result
    }

    suspend fun finish() = operation {
        val alreadyRequested = gate.withLock {
            requireState(SessionState.READY, SessionState.RUNNING, SessionState.FINISHING, SessionState.FINISHED)
            when (mutableState.value) {
                SessionState.FINISHING, SessionState.FINISHED -> true
                else -> {
                    if (!awaitingInput) throw LifecycleViolation("drain pending input before finish")
                    false
                }
            }
        }
        if (!alreadyRequested) {
            nativeCall { native.finish() }
            publish { mutableState.value = SessionState.FINISHING }
        }
    }

    /** Repeated/concurrent callers observe one release result, even if cancelled. */
    suspend fun close() {
        if (inNativeAncestry())
            throw LifecycleViolation("cannot close from in-flight native operation")
        withContext(NonCancellable) {
            val leader = gate.withLock {
                when (mutableState.value) {
                    SessionState.CLOSING, SessionState.CLOSED -> false
                    else -> { mutableState.value = SessionState.CLOSING; true }
                }
            }
            if (leader) {
                val result = runCatching { serial.withLock { withContext(nativeMarker()) { native.close() } } }
                gate.withLock { mutableState.value = SessionState.CLOSED }
                released.complete(result)
            }
            released.await().getOrThrow()
        }
    }

    // Keep the immutable identity ancestry when crossing a different
    // session's native call (A -> B -> A is still reentrant). Context is
    // inherited by structured children, including native close callbacks.
    private suspend fun inNativeAncestry(): Boolean =
        currentCoroutineContext()[NativeOperation]?.ancestry?.any { it === this } == true

    private suspend fun nativeMarker(): NativeOperation =
        NativeOperation(currentCoroutineContext()[NativeOperation]?.ancestry.orEmpty() + this)

    private suspend fun <T> operation(block: suspend () -> T): T {
        if (inNativeAncestry())
            throw LifecycleViolation("reentrant native operation")
        // Cancellation while waiting for this mutex never invokes native or
        // poisons other already-running operations.
        return serial.withLock {
            currentCoroutineContext().ensureActive()
            block()
        }
    }

    private suspend fun <T> nativeCall(block: suspend () -> T): T = try {
        // Don't interrupt unsafe C/Worker operation; discard result if the
        // caller cancelled before the call returned.
        val result = withContext(NonCancellable + nativeMarker()) { block() }
        currentCoroutineContext().ensureActive()
        result
    } catch (failure: Throwable) {
        markFailed()
        throw failure
    }

    private suspend fun publish(update: () -> Unit) {
        try {
            currentCoroutineContext().ensureActive()
            gate.withLock {
                currentCoroutineContext().ensureActive()
                if (mutableState.value == SessionState.CLOSING || mutableState.value == SessionState.CLOSED)
                    throw LifecycleViolation("session closing")
                update()
            }
        } catch (failure: Throwable) {
            markFailed()
            throw failure
        }
    }

    private suspend fun markFailed() = withContext(NonCancellable) {
        gate.withLock {
            if (mutableState.value != SessionState.CLOSING && mutableState.value != SessionState.CLOSED)
                mutableState.value = SessionState.FAILED
        }
    }

    private fun requireState(vararg allowed: SessionState) {
        if (mutableState.value !in allowed) throw LifecycleViolation("session is ${mutableState.value}")
    }

    private fun protocol(message: String): Nothing =
        throw TransportFailure(TransportOperation.NEXT, TransportFailureKind.PROTOCOL, message)
}
