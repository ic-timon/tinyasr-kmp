// Scoped capture lifecycle, independent of permission or OS backend.
package io.github.ictimon.tinyasr.audio

import kotlinx.coroutines.*
import kotlinx.coroutines.flow.*
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import io.github.ictimon.tinyasr.PcmChunk
import io.github.ictimon.tinyasr.PcmFormat
import io.github.ictimon.tinyasr.PcmSource
import io.github.ictimon.tinyasr.OwnedAudioInput
import io.github.ictimon.tinyasr.AsrException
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


// A shared release result may be observed by several cleanup paths; retain
// its exception once for this primary, without relying on debug wrappers.
private fun Throwable.addCleanupOnce(cleanup: Throwable) {
    if (this !== cleanup && suppressedExceptions.none { it === cleanup }) addSuppressed(cleanup)
}

private fun preferJobCancellation(failure: Throwable, vararg originalJobs: Job): Throwable {
    // A CancellationException already raised by the original collection is
    // still cancellation. Otherwise use the original inactive Job's cause.
    if (failure is CancellationException) return failure
    for (job in originalJobs) {
        try { job.ensureActive() }
        catch (cancelled: CancellationException) {
            cancelled.addCleanupOnce(failure)
            return cancelled
        }
    }
    return failure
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
            is Preparation.Rejected -> {
                currentCoroutineContext().ensureActive()
                block(AuthorizationResult.Rejected(prepared.reason, prepared.observed))
            }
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
                        if (primary != null) primary.addCleanupOnce(cleanup) else throw cleanup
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
        context.ensureActive()
        val scope = context[AuthorizationScope]
        val job = context.job
        if (scope?.config !== this || !scope.job.owns(job))
            throw CaptureException(CaptureFault.ScopeExpired)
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
                        .exceptionOrNull()?.let(failure::addCleanupOnce)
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
    val scopeJob = currentCoroutineContext().job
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
        // Public exception type is not provenance. Before a capture is
        // assigned no user block ran; after that only this capture's own
        // outcome can yield to cancellation. A downstream throw is primary.
        val coordinatorOutcome = failure is CaptureException &&
            (capture?.isCoordinatorOutcome(failure) ?: true)
        val reason = when {
            failure is CancellationException -> CaptureFault.Cancelled
            coordinatorOutcome -> (failure as CaptureException).fault
            else -> CaptureFault.ConsumerFailed
        }
        val cleanup = runCatching { capture?.abortFromScope(reason) }.exceptionOrNull()
        val outgoing = if (coordinatorOutcome) preferJobCancellation(failure, scopeJob) else failure
        cleanup?.let(outgoing::addCleanupOnce)
        primary = outgoing
        throw outgoing
    } finally {
        runCatching { capture?.close() }.exceptionOrNull()?.let { cleanup ->
            if (primary != null) primary.addCleanupOnce(cleanup) else throw cleanup
        }
    }
}

internal class ScopedMicrophone(
    private val backend: CaptureBackendSession,
    private val owner: Job,
) : Microphone, OwnedAudioInput {
    private val gate = Mutex()
    private val mutableState = MutableStateFlow(CaptureState(CapturePhase.Recording))
    override val state: StateFlow<CaptureState> = mutableState.asStateFlow()
    override val format = PcmFormat()
    private var collected = false
    private var emitting = false
    private var frames = 0L
    private var releasing: CompletableDeferred<Result<Unit>>? = null
    private var stopping: CompletableDeferred<Result<Unit>>? = null
    private val outcomeOrigin = Any()
    // One collector. Keep its actual thrown downstream exception across the
    // scope boundary; even a rethrown coordinator exception is downstream
    // if it arrived from emit. This is reference provenance, not a type test.
    private var downstreamThrown: Throwable? = null

    private fun captureFailure(reason: CaptureFault) = CaptureException(reason, outcomeOrigin)

    internal suspend fun isCoordinatorOutcome(failure: CaptureException): Boolean =
        withContext(NonCancellable) {
            gate.withLock { failure.coordinatorOrigin === outcomeOrigin && failure !== downstreamThrown }
        }

    private fun activeFailure(): CaptureException =
        captureFailure((state.value.outcome as? CaptureOutcome.Aborted)?.reason ?: CaptureFault.ScopeExpired)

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
        owner.ensureActive()
        if (state.value.phase == CapturePhase.Closed) throw activeFailure()
    }

    internal suspend fun requireDelivered() = gate.withLock {
        owner.ensureActive()
        if (state.value.outcome !is CaptureOutcome.Delivered)
            throw captureFailure((state.value.outcome as? CaptureOutcome.Aborted)?.reason ?: CaptureFault.ClosedBeforeEof)
    }

    private val captureChunks: Flow<PcmChunk> = flow {
        // Guard on source object, not on the recognition task. A second
        // collection must not abort an already admitted first collector.
        val collector = currentCoroutineContext().job
        gate.withLock {
            collector.ensureActive()
            owner.ensureActive()
            if (collected) throw captureFailure(CaptureFault.AlreadyConsumed)
            if (state.value.phase == CapturePhase.Closed) throw activeFailure()
            collected = true
        }
        var downstreamFailure: Throwable? = null
        try {
            backend.chunks.catch { failure ->
                // Capture failure is typed, but caller/downstream
                // cancellation and exceptions are not intercepted here.
                collector.ensureActive()
                owner.ensureActive()
                val reason = (state.value.outcome as? CaptureOutcome.Aborted)?.reason
                    ?: backend.faults.value
                    ?: (failure as? CaptureException)?.fault
                    ?: CaptureFault.BackendFailure
                throw captureFailure(reason)
            }.collect { chunk ->
                gate.withLock {
                    collector.ensureActive()
                    owner.ensureActive()
                    if (state.value.phase == CapturePhase.Closed) throw activeFailure()
                    backend.faults.value?.let { throw captureFailure(it) }
                    if (emitting) throw captureFailure(CaptureFault.InvalidPcm)
                    if (chunk.firstFrame != frames || chunk.frameCount <= 0 ||
                        chunk.frameCount > Long.MAX_VALUE - frames)
                        throw captureFailure(CaptureFault.InvalidPcm)
                    frames += chunk.frameCount
                    emitting = true
                }
                // No gate held across downstream emit. At most this admitted
                // chunk can already be in flight when a fault/close arrives.
                try { emit(chunk) }
                catch (failure: Throwable) {
                    downstreamFailure = failure
                    withContext(NonCancellable) { gate.withLock { downstreamThrown = failure } }
                    throw failure
                }
                finally { withContext(NonCancellable) { gate.withLock { emitting = false } } }
            }
            // EOF may race the producer's stop settlement. Wait outside gate.
            val pending = gate.withLock { stopping }
            pending?.await()?.getOrThrow()
            gate.withLock {
                collector.ensureActive()
                owner.ensureActive()
                if (state.value.phase == CapturePhase.Closed) throw activeFailure()
                backend.faults.value?.let { throw captureFailure(it) }
                if (state.value.phase != CapturePhase.Draining)
                    throw captureFailure(CaptureFault.UnexpectedEnd)
            }
            withContext(NonCancellable) {
                try {
                    release()
                } catch (failure: Throwable) {
                    val original = gate.withLock {
                        markAbortLocked(backend.terminalFault() ?: if (!owner.isActive || !collector.isActive)
                            CaptureFault.Cancelled else CaptureFault.BackendFailure)
                        (state.value.outcome as CaptureOutcome.Aborted).reason
                    }
                    val outgoing = preferJobCancellation(failure, collector, owner)
                    if (outgoing is CancellationException) throw outgoing
                    if (original != CaptureFault.BackendFailure)
                        throw captureFailure(original).also { it.addCleanupOnce(failure) }
                    throw failure
                }
                // The terminal commit is AFTER resource settlement. A fault,
                // canceled owner/collector or explicit abort can win until here.
                gate.withLock {
                    // Logical abort may have won earlier. Preserve that
                    // state, but never turn a canceled Job into a domain
                    // exception (which would fail a non-supervisor sibling).
                    val fault = backend.terminalFault()
                    if (fault != null) markAbortLocked(fault)
                    if (!collector.isActive || !owner.isActive)
                        markAbortLocked(CaptureFault.Cancelled)
                    collector.ensureActive()
                    owner.ensureActive()
                    if (state.value.phase == CapturePhase.Closed) throw activeFailure()
                    mutableState.value = state.value.copy(phase = CapturePhase.Closed, outcome = CaptureOutcome.Delivered(frames))
                }
            }
        } catch (failure: Throwable) {
            val reason = when {
                failure is CancellationException -> CaptureFault.Cancelled
                failure === downstreamFailure -> CaptureFault.ConsumerFailed
                failure is CaptureException && isCoordinatorOutcome(failure) -> failure.fault
                else -> CaptureFault.ConsumerFailed
            }
            val cleanup = runCatching { abort(reason) }.exceptionOrNull()
            // A genuine downstream exception is primary. Only synthesized
            // capture/backend outcomes yield to actual Job cancellation.
            val outgoing = if (failure === downstreamFailure) failure
                else preferJobCancellation(failure, collector, owner)
            cleanup?.let(outgoing::addCleanupOnce)
            throw outgoing
        }
    }

    override val source: PcmSource = PcmSource.singleUse(captureChunks)
    // The core and direct PCM readers share the exact same preclaim guard.
    // Direct callers retain the capture-domain duplicate-attempt error.
    override val chunks: Flow<PcmChunk> = source.chunks.catch {
        if (it is AsrException.InputConsumed) throw captureFailure(CaptureFault.AlreadyConsumed)
        throw it
    }

    override suspend fun stop() {
        val caller = currentCoroutineContext().job
        caller.ensureActive()
        owner.ensureActive()
        withContext(NonCancellable) {
            val (completion, first) = gate.withLock {
                caller.ensureActive()
                owner.ensureActive()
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
                val cleanup = runCatching { abort(CaptureFault.BackendFailure) }.exceptionOrNull()
                val outgoing = preferJobCancellation(failure, caller, owner)
                cleanup?.let(outgoing::addCleanupOnce)
                throw outgoing
            }
            caller.ensureActive()
            owner.ensureActive()
        }
    }

    override suspend fun close() = abort(CaptureFault.ClosedBeforeEof)
}
