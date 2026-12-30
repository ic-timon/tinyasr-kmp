// Executable proposal semantics with injected fake backend; no OS adapter.
package tinyasr.audio.proposal

import kotlinx.coroutines.*
import kotlinx.coroutines.flow.*
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import tinyasr.proposal.PcmChunk
import tinyasr.proposal.PcmFormat
import kotlin.coroutines.AbstractCoroutineContextElement
import kotlin.coroutines.CoroutineContext

private class AuthorizationScope(val config: AuthorizedMicrophoneConfig) :
    AbstractCoroutineContextElement(Key) {
    companion object Key : CoroutineContext.Key<AuthorizationScope>
}

/** Platform factory returns this host; no public constructor allowing forged grants. */
class MicrophoneHost internal constructor(private val backend: CaptureBackend) {
    val capabilities: CaptureCapabilities get() = backend.capabilities
    suspend fun inspect(): AccessSnapshot = backend.inspect()

    /** Explicit user action only; may prompt or prepare live tracks (Web).
     * No unscoped grant escapes: abandonment is shielded on scope exit. */
    suspend fun <T> withAuthorization(
        request: MicrophoneRequest = MicrophoneRequest(),
        block: suspend (AuthorizationResult) -> T,
    ): T = coroutineScope {
        currentCoroutineContext().ensureActive()
        if (backend.capabilities.support == CaptureSupport.Unsupported) {
            return@coroutineScope block(AuthorizationResult.Rejected(CaptureFault.Unsupported,
                AccessSnapshot(PermissionObservation.NotApplicable)))
        }
        when (val prepared = backend.prepare(request)) {
            is Preparation.Rejected -> block(AuthorizationResult.Rejected(prepared.reason, prepared.observed))
            is Preparation.Prepared -> {
                var config: AuthorizedMicrophoneConfig? = null
                var primary: Throwable? = null
                try {
                    val owned = AuthorizedMicrophoneConfig(prepared.permit)
                    config = owned
                    currentCoroutineContext().ensureActive()
                    withContext(AuthorizationScope(owned)) { block(AuthorizationResult.Ready(owned)) }
                } catch (failure: Throwable) {
                    primary = failure
                    throw failure
                } finally {
                    runCatching { if (config != null) config.expire() else withContext(NonCancellable) { prepared.permit.abandon() } }.exceptionOrNull()?.let { cleanup ->
                        if (primary != null) primary.addSuppressed(cleanup) else throw cleanup
                    }
                }
            }
        }
    }
}

/** Opaque single-attempt resource, bound to the explicit authorization scope. */
class AuthorizedMicrophoneConfig internal constructor(private val permit: PreparedCapture) {
    private val gate = Mutex()
    private var claimed = false
    private var expired = false
    private var capture: ScopedMicrophone? = null

    internal suspend fun claim(): ScopedMicrophone {
        if (currentCoroutineContext()[AuthorizationScope]?.config !== this)
            throw CaptureException(CaptureFault.ScopeExpired)
        currentCoroutineContext().ensureActive()
        // Shield only bounded non-prompt resource start/transfer, never
        // the pending platform authorization operation.
        return withContext(NonCancellable) {
            gate.withLock {
                if (expired) throw CaptureException(CaptureFault.ScopeExpired)
                if (claimed) throw CaptureException(CaptureFault.AlreadyConsumed)
                claimed = true
                var acquired: CaptureBackendSession? = null
                try {
                    val session = permit.start()
                    acquired = session
                    ScopedMicrophone(session).also { capture = it }
                } catch (failure: Throwable) {
                    runCatching { if (acquired != null) acquired.close() else permit.abandon() }
                        .exceptionOrNull()?.let(failure::addSuppressed)
                    throw failure
                }
            }
        }
    }

    internal suspend fun expire() = withContext(NonCancellable) {
        gate.withLock {
            if (!expired) {
                expired = true
                if (!claimed) permit.abandon()
                else capture?.close()
            }
        }
    }
}

/** An authorization scope is explicit, and doesn't re-request permission. */
suspend fun <T> withMicrophone(
    authorizedConfig: AuthorizedMicrophoneConfig,
    block: suspend (Microphone) -> T,
): T = coroutineScope {
    // Assign in shield to avoid a successful start being lost at suspension
    // return. claim checks identity in the inherited AuthorizationScope.
    var capture: ScopedMicrophone? = null
    var primary: Throwable? = null
    try {
        currentCoroutineContext().ensureActive()
        withContext(NonCancellable) { capture = authorizedConfig.claim() }
        val mic = checkNotNull(capture)
        currentCoroutineContext().ensureActive()
        val watcher = launch(start = CoroutineStart.UNDISPATCHED) {
            mic.observeFault()
        }
        try {
            mic.requireUsable()
            val result = block(mic)
            currentCoroutineContext().ensureActive()
            mic.requireDelivered()
            result
        } finally { withContext(NonCancellable) { watcher.cancelAndJoin() } }
    } catch (failure: Throwable) {
        primary = failure
        val reason = when (failure) {
            is CancellationException -> CaptureFault.Cancelled
            is CaptureException -> failure.fault
            else -> CaptureFault.ConsumerFailed
        }
        runCatching { capture?.abortFromScope(reason) }.exceptionOrNull()?.let(failure::addSuppressed)
        throw failure
    } finally {
        runCatching { capture?.close() }.exceptionOrNull()?.let { cleanup ->
            if (primary != null) primary.addSuppressed(cleanup) else throw cleanup
        }
    }
}

internal class ScopedMicrophone(private val backend: CaptureBackendSession) : Microphone {
    private val gate = Mutex()
    private val mutableState = MutableStateFlow(CaptureState(CapturePhase.Recording))
    override val state: StateFlow<CaptureState> = mutableState.asStateFlow()
    override val format = PcmFormat()
    private var collected = false
    private var emitting = false
    private var frames = 0L
    private var releaseAttempted = false

    private fun activeFailure(): CaptureException =
        CaptureException((state.value.outcome as? CaptureOutcome.Aborted)?.reason ?: CaptureFault.ScopeExpired)

    private suspend fun releaseLocked() {
        if (!releaseAttempted) {
            releaseAttempted = true
            backend.close()
        }
    }

    private suspend fun abortLocked(reason: CaptureFault) {
        if (state.value.phase == CapturePhase.Closed) return
        mutableState.value = CaptureState(CapturePhase.Closed, CaptureOutcome.Aborted(reason))
        releaseLocked()
    }

    private suspend fun abort(reason: CaptureFault) = withContext(NonCancellable) {
        gate.withLock { abortLocked(reason) }
    }

    internal suspend fun abortFromScope(reason: CaptureFault) = abort(reason)

    internal suspend fun observeFault() {
        // Sticky fault wakes even if emitted before collector starts.
        val reason = backend.faults.filterNotNull().first()
        abort(reason)
    }

    internal suspend fun requireUsable() = gate.withLock {
        if (state.value.phase == CapturePhase.Closed) throw activeFailure()
    }

    internal suspend fun requireDelivered() = gate.withLock {
        if (state.value.outcome !is CaptureOutcome.Delivered)
            throw CaptureException((state.value.outcome as? CaptureOutcome.Aborted)?.reason ?: CaptureFault.ClosedBeforeEof)
    }

    override val chunks: Flow<PcmChunk> = flow {
        // Guard on source object, not on the recognition task. A second
        // collection must not abort an already admitted first collector.
        gate.withLock {
            if (collected) throw CaptureException(CaptureFault.AlreadyConsumed)
            if (state.value.phase == CapturePhase.Closed) throw activeFailure()
            collected = true
        }
        try {
            backend.chunks.catch { failure ->
                // Capture failure is typed, but caller/downstream
                // cancellation and exceptions are not intercepted here.
                if (failure is CancellationException && !currentCoroutineContext().isActive) throw failure
                val reason = (state.value.outcome as? CaptureOutcome.Aborted)?.reason
                    ?: backend.faults.value
                    ?: (failure as? CaptureException)?.fault
                    ?: CaptureFault.BackendFailure
                throw CaptureException(reason)
            }.collect { chunk ->
                gate.withLock {
                    if (state.value.phase == CapturePhase.Closed) throw activeFailure()
                    backend.faults.value?.let { throw CaptureException(it) }
                    if (emitting) throw CaptureException(CaptureFault.InvalidPcm)
                    if (chunk.firstFrame != frames || chunk.frameCount <= 0 ||
                        chunk.frameCount > Long.MAX_VALUE - frames)
                        throw CaptureException(CaptureFault.InvalidPcm)
                    frames += chunk.frameCount
                    emitting = true
                }
                // No gate held across downstream emit. At most this admitted
                // chunk can already be in flight when a fault/close arrives.
                try { emit(chunk) }
                finally { withContext(NonCancellable) { gate.withLock { emitting = false } } }
            }
            withContext(NonCancellable) {
                gate.withLock {
                    if (state.value.phase == CapturePhase.Closed) throw activeFailure()
                    backend.faults.value?.let { throw CaptureException(it) }
                    if (state.value.phase != CapturePhase.Draining)
                        throw CaptureException(CaptureFault.UnexpectedEnd)
                    try {
                        releaseLocked()
                        mutableState.value = CaptureState(CapturePhase.Closed, CaptureOutcome.Delivered(frames))
                    } catch (failure: Throwable) {
                        mutableState.value = CaptureState(CapturePhase.Closed, CaptureOutcome.Aborted(CaptureFault.BackendFailure))
                        throw failure
                    }
                }
            }
        } catch (failure: Throwable) {
            val reason = when (failure) {
                is CancellationException -> CaptureFault.Cancelled
                is CaptureException -> failure.fault
                else -> CaptureFault.ConsumerFailed
            }
            runCatching { abort(reason) }.exceptionOrNull()?.let(failure::addSuppressed)
            throw failure
        }
    }

    override suspend fun stop() = withContext(NonCancellable) {
        gate.withLock {
            if (state.value.phase != CapturePhase.Recording) return@withLock
            try {
                backend.stopProducer()
                mutableState.value = CaptureState(CapturePhase.Draining)
            } catch (failure: Throwable) {
                runCatching { abortLocked(CaptureFault.BackendFailure) }.exceptionOrNull()?.let(failure::addSuppressed)
                throw failure
            }
        }
    }

    override suspend fun close() = abort(CaptureFault.ClosedBeforeEof)
}
