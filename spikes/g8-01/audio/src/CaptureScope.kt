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
    lateinit var job: Job
}

private fun Job.owns(candidate: Job): Boolean {
    val pending = ArrayDeque<Job>()
    pending.add(this)
    while (pending.isNotEmpty()) {
        val next = pending.removeLast()
        if (next === candidate) return true
        next.children.forEach { pending.add(it) }
    }
    return false
}

/** Platform factory returns this host; no public constructor allowing forged grants. */
class MicrophoneHost internal constructor(private val backend: CaptureBackend) {
    val capabilities: CaptureCapabilities get() = backend.capabilities
    suspend fun inspect(): AccessSnapshot = backend.inspect()

    /** Convenience for an explicit user action when typed rejection is enough. */
    suspend fun <T> withMicrophone(
        request: MicrophoneRequest = MicrophoneRequest(),
        block: suspend (Microphone) -> T,
    ): T = withAuthorization(request) { authorization ->
        when (authorization) {
            is AuthorizationResult.Rejected -> throw CaptureException(authorization.reason)
            is AuthorizationResult.Ready -> withMicrophone(authorization.config, block)
        }
    }

    /** Explicit user action only; may prompt or prepare live resources (any backend).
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
                    val scope = AuthorizationScope(owned)
                    withContext(scope) {
                        scope.job = currentCoroutineContext().job
                        block(AuthorizationResult.Ready(owned))
                    }
                } catch (failure: Throwable) {
                    primary = failure
                    throw failure
                } finally {
                    runCatching { if (config != null) config.expire() else withContext(NonCancellable) { prepared.permit.abandon() } }.exceptionOrNull()?.let { cleanup ->
                        if (primary != null) { if (primary !== cleanup) primary.addSuppressed(cleanup) } else throw cleanup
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

    internal fun requireOwner(context: CoroutineContext): Job {
        val scope = context[AuthorizationScope]
        val job = context.job
        if (scope?.config !== this || !scope.job.owns(job))
            throw CaptureException(CaptureFault.ScopeExpired)
        context.ensureActive()
        return job
    }

    internal suspend fun claim(owner: Job): ScopedMicrophone {
        owner.ensureActive()
        // Shield only bounded non-prompt resource start/transfer, never
        // the pending platform authorization operation.
        return withContext(NonCancellable) {
            gate.withLock {
                owner.ensureActive()
                if (expired) throw CaptureException(CaptureFault.ScopeExpired)
                if (claimed) throw CaptureException(CaptureFault.AlreadyConsumed)
                claimed = true
                var acquired: CaptureBackendSession? = null
                try {
                    val session = permit.start()
                    acquired = session
                    ScopedMicrophone(session, owner).also { capture = it }
                } catch (failure: Throwable) {
                    runCatching { if (acquired != null) acquired.close() else permit.abandon() }
                        .exceptionOrNull()?.takeIf { it !== failure }?.let(failure::addSuppressed)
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
    // return. Validate actual structured ancestry before replacing the caller Job.
    var capture: ScopedMicrophone? = null
    var primary: Throwable? = null
    try {
        val owner = authorizedConfig.requireOwner(currentCoroutineContext())
        withContext(NonCancellable) { capture = authorizedConfig.claim(owner) }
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
        runCatching { capture?.abortFromScope(reason) }.exceptionOrNull()?.takeIf { it !== failure }?.let(failure::addSuppressed)
        throw failure
    } finally {
        runCatching { capture?.close() }.exceptionOrNull()?.let { cleanup ->
            if (primary != null) { if (primary !== cleanup) primary.addSuppressed(cleanup) } else throw cleanup
        }
    }
}

internal class ScopedMicrophone(
    private val backend: CaptureBackendSession,
    private val owner: Job,
) : Microphone {
    private val gate = Mutex()
    private val mutableState = MutableStateFlow(CaptureState(CapturePhase.Recording))
    override val state: StateFlow<CaptureState> = mutableState.asStateFlow()
    override val format = PcmFormat()
    private var collected = false
    private var emitting = false
    private var frames = 0L
    private var releasing: CompletableDeferred<Result<Unit>>? = null
    private var stopping: CompletableDeferred<Result<Unit>>? = null

    private fun activeFailure(): CaptureException =
        CaptureException((state.value.outcome as? CaptureOutcome.Aborted)?.reason ?: CaptureFault.ScopeExpired)

    /** Share exactly one release attempt; neither release nor its wait holds state gate. */
    private suspend fun release() = withContext(NonCancellable) {
        val (completion, first, pendingStop) = gate.withLock {
            val existing = releasing
            if (existing != null) Triple(existing, false, stopping)
            else {
                val created = CompletableDeferred<Result<Unit>>()
                releasing = created
                mutableState.value = state.value.copy(release = CaptureRelease.Releasing)
                Triple(created, true, stopping)
            }
        }
        if (first) {
            pendingStop?.await() // cancellation/close can mark outcome while stop settles
            val result = runCatching { backend.close() }
            gate.withLock {
                mutableState.value = state.value.copy(release =
                    if (result.isSuccess) CaptureRelease.Released else CaptureRelease.Failed)
            }
            completion.complete(result)
        }
        completion.await().getOrThrow()
    }

    private fun markAbortLocked(reason: CaptureFault) {
        if (state.value.phase != CapturePhase.Closed)
            mutableState.value = state.value.copy(phase = CapturePhase.Closed, outcome = CaptureOutcome.Aborted(reason))
    }

    private suspend fun abort(reason: CaptureFault) = withContext(NonCancellable) {
        val mustRelease = gate.withLock {
            if (state.value.outcome is CaptureOutcome.Delivered) false
            else {
                markAbortLocked(backend.faults.value ?: if (!owner.isActive) CaptureFault.Cancelled else reason)
                true
            }
        }
        if (mustRelease) release()
    }

    internal suspend fun abortFromScope(reason: CaptureFault) = abort(reason)

    internal suspend fun observeFault() {
        // Sticky fault wakes even if emitted before collector starts.
        val reason = backend.faults.filterNotNull().first()
        // The failed release, if any, is memoized and surfaced by collector/
        // scope cleanup. It must not replace the original fault via a watcher
        // child exception that cancels the parent.
        runCatching { abort(reason) }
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
        val collector = currentCoroutineContext().job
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
                    owner.ensureActive()
                    collector.ensureActive()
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
            // EOF may race the producer's stop settlement. Wait outside gate.
            val pending = gate.withLock { stopping }
            pending?.await()?.getOrThrow()
            gate.withLock {
                if (state.value.phase == CapturePhase.Closed) throw activeFailure()
                owner.ensureActive()
                collector.ensureActive()
                backend.faults.value?.let { throw CaptureException(it) }
                if (state.value.phase != CapturePhase.Draining)
                    throw CaptureException(CaptureFault.UnexpectedEnd)
            }
            withContext(NonCancellable) {
                try {
                    release()
                } catch (failure: Throwable) {
                    val original = gate.withLock {
                        markAbortLocked(backend.faults.value ?: if (!owner.isActive || !collector.isActive)
                            CaptureFault.Cancelled else CaptureFault.BackendFailure)
                        (state.value.outcome as CaptureOutcome.Aborted).reason
                    }
                    if (!owner.isActive || !collector.isActive) {
                        try {
                            owner.ensureActive()
                            collector.ensureActive()
                        } catch (cancelled: CancellationException) {
                            if (cancelled !== failure) cancelled.addSuppressed(failure)
                            throw cancelled
                        }
                    }
                    if (original != CaptureFault.BackendFailure)
                        throw CaptureException(original).also { it.addSuppressed(failure) }
                    throw failure
                }
                // The terminal commit is AFTER resource settlement. A fault,
                // canceled owner/collector or explicit abort can win until here.
                gate.withLock {
                    if (state.value.phase == CapturePhase.Closed) throw activeFailure()
                    val fault = backend.faults.value ?: if (!owner.isActive || !collector.isActive)
                        CaptureFault.Cancelled else null
                    if (fault != null) {
                        markAbortLocked(fault)
                        if (fault == CaptureFault.Cancelled) {
                            owner.ensureActive()
                            collector.ensureActive()
                        }
                        throw CaptureException(fault)
                    }
                    mutableState.value = state.value.copy(phase = CapturePhase.Closed, outcome = CaptureOutcome.Delivered(frames))
                }
            }
        } catch (failure: Throwable) {
            val reason = when (failure) {
                is CancellationException -> CaptureFault.Cancelled
                is CaptureException -> failure.fault
                else -> CaptureFault.ConsumerFailed
            }
            runCatching { abort(reason) }.exceptionOrNull()?.takeIf { it !== failure }?.let(failure::addSuppressed)
            throw failure
        }
    }

    override suspend fun stop() = withContext(NonCancellable) {
        val (completion, first) = gate.withLock {
            if (state.value.phase != CapturePhase.Recording) return@withContext
            val existing = stopping
            if (existing != null) existing to false
            else CompletableDeferred<Result<Unit>>().also { stopping = it } to true
        }
        if (first) {
            val result = runCatching { backend.stopProducer() }
            gate.withLock {
                if (result.isSuccess && state.value.phase == CapturePhase.Recording)
                    mutableState.value = state.value.copy(phase = CapturePhase.Draining)
                else if (result.isFailure)
                    markAbortLocked(backend.faults.value ?: CaptureFault.BackendFailure)
            }
            completion.complete(result)
        }
        try { completion.await().getOrThrow() }
        catch (failure: Throwable) {
            runCatching { abort(CaptureFault.BackendFailure) }.exceptionOrNull()
                ?.takeIf { it !== failure }?.let(failure::addSuppressed)
            throw failure
        }
    }

    override suspend fun close() = abort(CaptureFault.ClosedBeforeEof)
}
