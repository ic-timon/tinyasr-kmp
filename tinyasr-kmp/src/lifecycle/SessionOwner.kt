package io.github.ictimon.tinyasr.internal.lifecycle

import kotlinx.coroutines.*
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import io.github.ictimon.tinyasr.internal.transport.*
import kotlin.coroutines.AbstractCoroutineContextElement
import kotlin.coroutines.CoroutineContext

private class LeaseContext(val owners: List<SessionOwner>) :
    AbstractCoroutineContextElement(Key) {
    companion object Key : CoroutineContext.Key<LeaseContext>
}

/** A scoped owner for independent sessions, not the public TinyAsr facade.
 *  Each lease is a child coroutine scope of its caller, never the caller's
 *  unrelated siblings. Dispose callback is an internal future resource seam.
 */
internal class SessionOwner(
    private val transport: RecognitionTransport? = null,
    private val dispose: suspend () -> Unit = {},
) {
    private class Lease(val job: Job, val collection: Boolean = false) {
        val done = CompletableDeferred<Throwable?>()
    }

    private val gate = Mutex()
    private val leases = mutableSetOf<Lease>()
    private var closing = false
    private val closed = CompletableDeferred<Result<Unit>>()

    suspend fun <T> withSession(
        request: TransportRequest,
        block: suspend (ManagedSession) -> T,
    ): T = coroutineScope {
        val lease = Lease(currentCoroutineContext().job)
        gate.withLock {
            if (closing) throw LifecycleViolation("owner closing")
            leases.add(lease)
        }
        var acquired: TransportSession? = null
        var session: ManagedSession? = null
        var primary: Throwable? = null
        val ancestor = currentCoroutineContext()[LeaseContext]?.owners.orEmpty()
        try {
            withContext(LeaseContext(ancestor + this@SessionOwner)) {
                // Assign inside the shield: cancellation at return must not
                // lose a newly created native resource.
                withContext(NonCancellable) {
                    val raw = checkNotNull(transport) { "session transport unavailable" }.create(request)
                    acquired = raw
                    val managed = ManagedSession(raw)
                    session = managed
                    if (managed.mode != request.mode) {
                        throw TransportFailure(TransportOperation.CREATE, TransportFailureKind.PROTOCOL, "session mode mismatch")
                    }
                }
                currentCoroutineContext().ensureActive()
                block(checkNotNull(session))
            }
        } catch (failure: Throwable) {
            primary = failure
            throw failure
        } finally {
            withContext(NonCancellable + LeaseContext(ancestor + this@SessionOwner)) {
                val cleanup = runCatching {
                    // No operation was admitted if wrapper construction failed.
                    val managed = session
                    if (managed != null) managed.close() else acquired?.close()
                }.exceptionOrNull()
                gate.withLock { leases.remove(lease) }
                lease.done.complete(cleanup)
                if (cleanup != null) {
                    // A cancelled coroutine scope can rethrow its Job's original
                    // cancellation cause rather than the exception observed at
                    // a suspension point (which may be stacktrace-recovered).
                    val cancellation = try {
                        lease.job.ensureActive()
                        null
                    } catch (e: CancellationException) { e }
                    fun attach(error: Throwable?) {
                        if (error != null && error !== cleanup &&
                            error.suppressedExceptions.none { it === cleanup }) error.addSuppressed(cleanup)
                    }
                    attach(primary)
                    if (cancellation !== primary) attach(cancellation)
                    if (primary == null) throw (cancellation ?: cleanup)
                }
            }
        }
    }

    /**
     * A lease for the public flow boundary, including downstream callbacks.
     * Use coroutineScope (not withContext with a new marker): SafeCollector
     * accepts structured scope jobs but rejects unrelated context elements.
     */
    suspend fun <T> withCollection(block: suspend () -> T): T = coroutineScope {
        val lease = Lease(currentCoroutineContext().job, collection = true)
        gate.withLock {
            if (closing) throw LifecycleViolation("owner closing")
            leases.add(lease)
        }
        try {
            currentCoroutineContext().ensureActive()
            coroutineScope { block() }
        } finally {
            withContext(NonCancellable) {
                gate.withLock { leases.remove(lease) }
                lease.done.complete(null)
            }
        }
    }

    private fun containsJob(root: Job, target: Job): Boolean {
        val pending = ArrayDeque<Job>()
        pending.add(root)
        while (pending.isNotEmpty()) {
            val candidate = pending.removeLast()
            if (candidate === target) return true
            candidate.children.forEach { pending.add(it) }
        }
        return false
    }

    /** Reject close from any descendant of this owner's active lease. */
    suspend fun close() {
        if (currentCoroutineContext()[LeaseContext]?.owners?.any { it === this } == true)
            throw LifecycleViolation("cannot close owner from its active lease")
        val caller = currentCoroutineContext().job
        val ancestors = currentCoroutineContext()[LeaseContext]?.owners.orEmpty()
        withContext(NonCancellable + LeaseContext(ancestors + this@SessionOwner)) {
            val active = gate.withLock {
                if (leases.any { it.collection && containsJob(it.job, caller) })
                    throw LifecycleViolation("cannot close owner from its active collection")
                if (closing) null else {
                    closing = true
                    leases.toList()
                }
            }
            if (active != null) {
                var failure: Throwable? = null
                fun collect(error: Throwable?) {
                    if (error == null) return
                    if (failure == null) failure = error
                    else if (failure !== error) failure.addSuppressed(error)
                }
                active.forEach { it.job.cancel(CancellationException("recognition owner closing")) }
                for (lease in active) {
                    collect(lease.done.await())
                    if (lease.collection) lease.job.join()
                }
                collect(runCatching { dispose() }.exceptionOrNull())
                closed.complete(failure?.let { Result.failure(it) } ?: Result.success(Unit))
            }
            closed.await().getOrThrow()
        }
    }
}
