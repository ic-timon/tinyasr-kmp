package io.github.ictimon.tinyasr.internal.lifecycle

import kotlinx.coroutines.*
import kotlinx.coroutines.test.*
import kotlin.test.*
import io.github.ictimon.tinyasr.internal.transport.*

@OptIn(ExperimentalCoroutinesApi::class)
class LifecycleTest {
    private val req = TransportRequest(TransportMode.LIVE, "en")
    private val pcm = floatArrayOf(0f)
    private fun failure(op: TransportOperation) =
        TransportFailure(op, TransportFailureKind.BACKEND, "test $op")
    private fun ControlledSession.count(name: String) = trace.count { it == "$name:start" }

    // Coroutine debug stacktrace recovery may wrap a CancellationException.
    // The original cancellation in the cause chain must retain cleanup.
    private fun Throwable.hasSuppressedCause(expected: Throwable): Boolean {
        val seen = mutableListOf<Throwable>()
        var cursor: Throwable? = this
        while (cursor != null && seen.none { it === cursor }) {
            if (cursor.suppressedExceptions.any { it === expected }) return true
            seen.add(cursor)
            cursor = cursor.cause
        }
        return false
    }

    @Test fun collectionLeaseRejectsSelfCloseAndWaitsForDeliveryCleanup() = runTest {
        var disposed = 0
        val owner = SessionOwner(ControlledTransport(emptyList())) { disposed++ }
        owner.withCollection {
            coroutineScope {
                assertFailsWith<LifecycleViolation> { owner.close() }
                async { assertFailsWith<LifecycleViolation> { owner.close() } }.await()
            }
        }
        assertEquals(0, disposed)
        val entered = CompletableDeferred<Unit>()
        val unwinding = CompletableDeferred<Unit>()
        val release = CompletableDeferred<Unit>()
        val unrelated = launch { awaitCancellation() }
        val collecting = launch {
            owner.withCollection {
                entered.complete(Unit)
                try { awaitCancellation() }
                finally {
                    withContext(NonCancellable) {
                        unwinding.complete(Unit)
                        release.await()
                    }
                }
            }
        }
        entered.await()
        val close = async { owner.close() }
        unwinding.await()
        assertFalse(close.isCompleted)
        assertEquals(0, disposed)
        assertTrue(unrelated.isActive)
        release.complete(Unit)
        close.await()
        collecting.join()
        assertTrue(collecting.isCancelled)
        assertEquals(1, disposed)
        assertTrue(unrelated.isActive)
        unrelated.cancelAndJoin()
        assertFailsWith<LifecycleViolation> { owner.withCollection { fail("closed owner admitted work") } }
        owner.close()
        assertEquals(1, disposed)
    }

    @Test fun normalStatesDrainAndRepeatedFinishClose() = runTest {
        val raw = ControlledSession().apply {
            reads.add(TransportRead.AwaitingInput)
            reads.add(TransportRead.LiveEvents(emptyList()))
            reads.add(TransportRead.Drained)
        }
        val owner = SessionOwner(ControlledTransport(listOf(raw)))
        owner.withSession(req) { s ->
            assertEquals(SessionState.READY,s.state.value)
            s.push(pcm)
            assertEquals(SessionState.RUNNING,s.state.value)
            assertFailsWith<LifecycleViolation> { s.push(pcm) }
            assertFailsWith<LifecycleViolation> { s.finish() }
            assertEquals(TransportRead.AwaitingInput,s.next())
            s.finish(); s.finish()
            assertEquals(SessionState.FINISHING,s.state.value)
            assertEquals(TransportRead.LiveEvents(emptyList()),s.next())
            assertEquals(SessionState.FINISHING,s.state.value)
            assertEquals(TransportRead.Drained,s.next())
            assertEquals(SessionState.FINISHED,s.state.value)
            assertEquals(TransportRead.Drained,s.next())
            s.finish()
            assertFailsWith<LifecycleViolation> { s.push(pcm) }
            s.close(); s.close()
            assertEquals(SessionState.CLOSED,s.state.value)
            assertFailsWith<LifecycleViolation> { s.next() }
        }
        owner.close(); owner.close()
        assertEquals(listOf("push:start","push:end","next:start","next:end","finish:start","finish:end",
            "next:start","next:end","next:start","next:end","close:start","close:end"), raw.trace)
    }

    @Test fun closingWaitsForInflightRejectsQueuedAndReleasesOnce() = runTest {
        val barrier = Barrier()
        val raw = ControlledSession().apply { pushBarrier = barrier }
        val s = ManagedSession(raw)
        val push = async { runCatching { s.push(pcm) } }
        barrier.entered.await()
        val close1 = async(start=CoroutineStart.UNDISPATCHED) { s.close() }
        val close2 = async(start=CoroutineStart.UNDISPATCHED) { s.close() }
        assertEquals(SessionState.CLOSING,s.state.value)
        val queued = async(start=CoroutineStart.UNDISPATCHED) { runCatching { s.push(pcm) } }
        assertFalse(close1.isCompleted)
        assertFalse(close2.isCompleted)
        assertEquals(listOf("push:start"),raw.trace)
        barrier.release.complete(Unit)
        assertIs<LifecycleViolation>(push.await().exceptionOrNull())
        assertIs<LifecycleViolation>(queued.await().exceptionOrNull())
        close1.await(); close2.await()
        assertEquals(SessionState.CLOSED,s.state.value)
        assertEquals(listOf("push:start","push:end","close:start","close:end"),raw.trace)
    }

    @Test fun finishRaceAndCancelledMutexWaiterDoNotRepeatNativeCalls() = runTest {
        val barrier=Barrier()
        val raw=ControlledSession().apply { finishBarrier=barrier; reads.add(TransportRead.Drained) }
        val s=ManagedSession(raw)
        val a=async { s.finish() }
        barrier.entered.await()
        val waiting=launch(start=CoroutineStart.UNDISPATCHED) { s.finish() }
        waiting.cancelAndJoin()
        val b=async(start=CoroutineStart.UNDISPATCHED) { s.finish() }
        assertEquals(listOf("finish:start"),raw.trace)
        barrier.release.complete(Unit)
        a.await(); b.await()
        assertEquals(1,raw.count("finish"))
        assertEquals(TransportRead.Drained,s.next())
        s.close()
        assertEquals(1,raw.count("close"))
    }

    @Test fun cancellationDuringCreateCannotLoseAllocatedResource() = runTest {
        val barrier=Barrier()
        val raw=ControlledSession()
        val transport=ControlledTransport(listOf(raw)).apply { createBarrier=barrier }
        val owner=SessionOwner(transport)
        var called=false
        val task=async { owner.withSession(req) { called=true } }
        barrier.entered.await()
        task.cancel(CancellationException("caller cancelled create"))
        assertTrue(raw.trace.isEmpty())
        barrier.release.complete(Unit)
        assertFailsWith<CancellationException> { task.await() }
        assertFalse(called)
        assertEquals(listOf("create:start","create:end"),transport.trace)
        assertEquals(1,raw.count("close"))
        owner.close()
    }

    @Test fun cancellationDuringPushNextFinishSettlesCallThenCloses() = runTest {
        for (op in listOf("push","next","finish")) {
            val barrier=Barrier()
            val raw=ControlledSession()
            when (op) {
                "push" -> raw.pushBarrier=barrier
                "next" -> { raw.nextBarrier=barrier; raw.reads.add(TransportRead.AwaitingInput) }
                "finish" -> raw.finishBarrier=barrier
            }
            val owner=SessionOwner(ControlledTransport(listOf(raw)))
            var success=false
            val task=async {
                owner.withSession(req) { s ->
                    when (op) {
                        "push" -> s.push(pcm)
                        "next" -> { s.push(pcm); s.next() }
                        else -> s.finish()
                    }
                    success=true
                }
            }
            barrier.entered.await()
            task.cancel(CancellationException("cancel $op"))
            runCurrent()
            assertEquals(0,raw.count("close"))
            barrier.release.complete(Unit)
            assertFailsWith<CancellationException> { task.await() }
            assertFalse(success)
            assertEquals(1,raw.count("close"))
            assertTrue(raw.trace.indexOf("$op:end") < raw.trace.indexOf("close:start"))
            owner.close()
        }
    }

    @Test fun ownerCloseCancelsOnlyLeasesWaitsIndependentSessionsAndDisposes() = runTest {
        val aBarrier=Barrier()
        val bBarrier=Barrier()
        val a=ControlledSession().apply { pushBarrier=aBarrier }
        val b=ControlledSession().apply { pushBarrier=bBarrier }
        var disposed=0
        val owner=SessionOwner(ControlledTransport(listOf(a,b))) {
            assertEquals(1,a.count("close")); assertEquals(1,b.count("close")); disposed++
        }
        val aTask=async { owner.withSession(req) { it.push(pcm) } }
        aBarrier.entered.await()
        val bTask=async { owner.withSession(req) { it.push(pcm) } }
        bBarrier.entered.await() // independent, both in flight
        val siblingRelease=CompletableDeferred<Unit>()
        val sibling=launch(start=CoroutineStart.UNDISPATCHED) { siblingRelease.await() }
        val c1=async(start=CoroutineStart.UNDISPATCHED) { owner.close() }
        val c2=async(start=CoroutineStart.UNDISPATCHED) { owner.close() }
        assertFailsWith<LifecycleViolation> { owner.withSession(req) {} }
        assertFalse(c1.isCompleted)
        assertFalse(c2.isCompleted)
        assertTrue(sibling.isActive)
        aBarrier.release.complete(Unit)
        runCurrent()
        assertEquals(1,a.count("close"))
        assertEquals(0,disposed)
        bBarrier.release.complete(Unit)
        c1.await(); c2.await()
        assertFailsWith<CancellationException> { aTask.await() }
        assertFailsWith<CancellationException> { bTask.await() }
        assertEquals(1,disposed)
        assertTrue(sibling.isActive)
        siblingRelease.complete(Unit); sibling.join()
    }

    @Test fun closeOwnerDuringCreateWaitsForCleanup() = runTest {
        val barrier=Barrier()
        val raw=ControlledSession()
        val transport=ControlledTransport(listOf(raw)).apply { createBarrier=barrier }
        var disposed=false
        val owner=SessionOwner(transport) { assertEquals(1,raw.count("close")); disposed=true }
        val lease=async { owner.withSession(req) { error("must not run") } }
        barrier.entered.await()
        val close=async(start=CoroutineStart.UNDISPATCHED) { owner.close() }
        assertFalse(close.isCompleted)
        assertFalse(disposed)
        barrier.release.complete(Unit)
        close.await()
        assertFailsWith<CancellationException> { lease.await() }
        assertTrue(disposed)
    }

    @Test fun selfCloseRejectedInsideLeaseIncludingChild() = runTest {
        val raw=ControlledSession()
        val owner=SessionOwner(ControlledTransport(listOf(raw)))
        owner.withSession(req) {
            assertFailsWith<LifecycleViolation> { owner.close() }
            coroutineScope {
                async { assertFailsWith<LifecycleViolation> { owner.close() } }.await()
            }
            assertEquals(0,raw.count("close"))
        }
        owner.close()
        assertEquals(1,raw.count("close"))
    }

    @Test fun cancelledCloseCallerStillCompletesExactlyOnce() = runTest {
        val barrier=Barrier()
        val raw=ControlledSession().apply { closeBarrier=barrier }
        val s=ManagedSession(raw)
        val a=async { s.close() }
        barrier.entered.await()
        a.cancel(CancellationException("close caller cancelled"))
        val b=async(start=CoroutineStart.UNDISPATCHED) { s.close() }
        assertFalse(b.isCompleted)
        assertEquals(SessionState.CLOSING,s.state.value)
        barrier.release.complete(Unit)
        b.await()
        assertFailsWith<CancellationException> { a.await() }
        assertEquals(SessionState.CLOSED,s.state.value)
        assertEquals(1,raw.count("close"))
        s.close()
    }

    @Test fun cancelledLeaseDuringCleanupStillWaitsForRelease() = runTest {
        val barrier=Barrier()
        val raw=ControlledSession().apply { closeBarrier=barrier }
        val owner=SessionOwner(ControlledTransport(listOf(raw)))
        val task=async { owner.withSession(req) {} }
        barrier.entered.await()
        task.cancel(CancellationException("cancel during cleanup"))
        val close=async(start=CoroutineStart.UNDISPATCHED) { owner.close() }
        assertFalse(close.isCompleted)
        barrier.release.complete(Unit)
        close.await()
        assertFailsWith<CancellationException> { task.await() }
        assertEquals(1,raw.count("close"))
    }

    @Test fun operationFailureAndCleanupFailurePreservePrimary() = runTest {
        for (op in listOf("push","next","finish")) {
            val main=failure(when(op) { "push"->TransportOperation.PUSH; "next"->TransportOperation.NEXT; else->TransportOperation.FINISH })
            val cleanup=failure(TransportOperation.CLOSE)
            val raw=ControlledSession().apply {
                when(op) { "push"->pushFailure=main; "next"->nextFailure=main; else->finishFailure=main }
                closeFailure=cleanup
            }
            val owner=SessionOwner(ControlledTransport(listOf(raw)))
            val thrown=assertFailsWith<TransportFailure> {
                owner.withSession(req) { s ->
                    try {
                        when(op) {
                            "push"->s.push(pcm)
                            "next"->{ s.push(pcm); s.next() }
                            else->s.finish()
                        }
                    } catch(e:TransportFailure) {
                        assertEquals(SessionState.FAILED,s.state.value)
                        assertFailsWith<LifecycleViolation> { s.push(pcm) }
                        throw e
                    }
                }
            }
            assertSame(main,thrown)
            assertTrue(thrown.suppressedExceptions.any { it === cleanup })
            assertEquals(1,raw.count("close"))
            owner.close()
        }
    }

    @Test fun createFailureAndRepeatedReleaseFailure() = runTest {
        val createError=failure(TransportOperation.CREATE)
        val transport=ControlledTransport(emptyList()).apply { createFailure=createError }
        val owner=SessionOwner(transport)
        assertSame(createError,assertFailsWith<TransportFailure> { owner.withSession(req) {} })
        owner.close()
        val closeError=failure(TransportOperation.CLOSE)
        val raw=ControlledSession().apply { closeFailure=closeError }
        val s=ManagedSession(raw)
        repeat(2) { assertSame(closeError,assertFailsWith<TransportFailure> { s.close() }) }
        assertEquals(1,raw.count("close"))
        assertEquals(SessionState.CLOSED,s.state.value)
        assertFailsWith<LifecycleViolation> { s.push(pcm) }
    }

    @Test fun closeDuringFinishWaitsAndCannotReportSuccess() = runTest {
        val barrier = Barrier()
        val raw = ControlledSession().apply { finishBarrier = barrier }
        val s = ManagedSession(raw)
        val finishing = async { runCatching { s.finish() } }
        barrier.entered.await()
        val close = async(start=CoroutineStart.UNDISPATCHED) { s.close() }
        assertEquals(SessionState.CLOSING, s.state.value)
        assertFalse(close.isCompleted)
        barrier.release.complete(Unit)
        assertIs<LifecycleViolation>(finishing.await().exceptionOrNull())
        close.await()
        assertEquals(listOf("finish:start","finish:end","close:start","close:end"),raw.trace)
        assertEquals(SessionState.CLOSED,s.state.value)
        assertFailsWith<LifecycleViolation> { s.next() }
    }

    @Test fun cancellationPreservesCauseAndAttachesCleanupFailure() = runTest {
        val barrier = Barrier()
        val cleanup = failure(TransportOperation.CLOSE)
        val raw = ControlledSession().apply { pushBarrier=barrier; closeFailure=cleanup }
        val owner=SessionOwner(ControlledTransport(listOf(raw)))
        val observed=CompletableDeferred<Throwable>()
        val task=async {
            try { owner.withSession(req) { it.push(pcm) } }
            catch (e:Throwable) { observed.complete(e); throw e }
        }
        barrier.entered.await()
        val cause=CancellationException("original cancellation")
        task.cancel(cause)
        barrier.release.complete(Unit)
        assertFailsWith<CancellationException> { task.await() }
        val e=assertIs<CancellationException>(observed.await())
        assertEquals(cause.message,e.message)
        assertTrue(cause.suppressedExceptions.any { it === cleanup })
        assertTrue(e.hasSuppressedCause(cleanup))
        assertEquals(1,raw.count("close"))
        owner.close()
    }

    @Test fun acquiredWrongModeReleasedBeforeReportingCreateFailure() = runTest {
        val raw=ControlledSession(TransportMode.FILE)
        val owner=SessionOwner(ControlledTransport(listOf(raw)))
        val e=assertFailsWith<TransportFailure> { owner.withSession(req) { error("must not run") } }
        assertEquals(TransportOperation.CREATE,e.operation)
        assertEquals(TransportFailureKind.PROTOCOL,e.kind)
        assertEquals(1,raw.count("close"))
        owner.close()
    }

    @Test fun disposeFailureIsReplayedWithoutSecondDisposal() = runTest {
        var calls=0
        val error=failure(TransportOperation.CLOSE)
        val owner=SessionOwner(ControlledTransport(emptyList())) { calls++; throw error }
        repeat(2) { assertSame(error,assertFailsWith<TransportFailure> { owner.close() }) }
        assertEquals(1,calls)
    }

    @Test fun escapedSessionIsClosedAndCannotReachNative() = runTest {
        val raw=ControlledSession()
        val owner=SessionOwner(ControlledTransport(listOf(raw)))
        val escaped=owner.withSession(req) { it }
        assertEquals(SessionState.CLOSED,escaped.state.value)
        assertFailsWith<LifecycleViolation> { escaped.push(pcm) }
        assertEquals(listOf("close:start","close:end"),raw.trace)
        owner.close()
    }

    @Test fun ownerCloseReportsLeaseCleanupFailureWithoutFalseSuccess() = runTest {
        val barrier=Barrier()
        val cleanup=failure(TransportOperation.CLOSE)
        val raw=ControlledSession().apply { pushBarrier=barrier; closeFailure=cleanup }
        var disposal=0
        val owner=SessionOwner(ControlledTransport(listOf(raw))) { disposal++ }
        val observed=CompletableDeferred<Throwable>()
        val task=async {
            try { owner.withSession(req) { it.push(pcm) } }
            catch (e:Throwable) { observed.complete(e); throw e }
        }
        barrier.entered.await()
        val close=async(start=CoroutineStart.UNDISPATCHED) { runCatching { owner.close() } }
        assertFalse(close.isCompleted)
        barrier.release.complete(Unit)
        assertSame(cleanup,close.await().exceptionOrNull())
        assertFailsWith<CancellationException> { task.await() }
        val cancel = assertIs<CancellationException>(observed.await())
        assertTrue(cancel.hasSuppressedCause(cleanup))
        assertSame(cleanup,assertFailsWith<TransportFailure> { owner.close() })
        assertEquals(1,raw.count("close"))
        assertEquals(1,disposal)
    }

    @Test fun directAndNestedNativeOperationRejectIdentityAncestry() = runTest {
        val rawA = ControlledSession()
        val rawB = ControlledSession()
        val a = ManagedSession(rawA)
        val b = ManagedSession(rawB)
        rawA.pushCallback = {
            assertFailsWith<LifecycleViolation> { a.finish() }
            assertFailsWith<LifecycleViolation> { a.close() }
            b.push(pcm) // Valid A -> B must not be rejected.
        }
        rawB.pushCallback = {
            coroutineScope {
                val child = async(start=CoroutineStart.UNDISPATCHED) {
                    runCatching { a.finish() }
                }
                // Safe under the old bug: this mutex wait is cancellable.
                // Cancel and join before failing rather than hanging A.
                if (!child.isCompleted) {
                    child.cancelAndJoin()
                    fail("nested A -> B -> A operation waited on its own mutex")
                }
                assertIs<LifecycleViolation>(child.await().exceptionOrNull())
                assertFailsWith<LifecycleViolation> { b.finish() }
            }
        }
        a.push(pcm)
        assertEquals(SessionState.RUNNING,a.state.value)
        assertEquals(SessionState.RUNNING,b.state.value)
        assertEquals(1,rawA.count("push"))
        assertEquals(1,rawB.count("push"))
        assertEquals(0,rawA.count("finish"))
        a.close(); b.close()
    }

    @Test fun nestedNativeCloseCallbackRejectsAncestorCloseWithoutWaiting() = runTest {
        val rawA=ControlledSession()
        val rawB=ControlledSession()
        val a=ManagedSession(rawA)
        val b=ManagedSession(rawB)
        var nested: Deferred<Result<Unit>>? = null
        var detached: CoroutineScope? = null
        var immediate=false
        rawA.closeCallback = {
            assertFailsWith<LifecycleViolation> { a.close() }
            b.push(pcm)
        }
        rawB.pushCallback = {
            // A.close itself is shielded; under a broken ancestry guard a
            // nested close would suspend forever if we awaited it here.
            // Preserve context ancestry, replace only the Job for this
            // bounded regression, and await outside A's callback. If the
            // guard is broken, A can still finish and wake the waiter.
            val scope = CoroutineScope(currentCoroutineContext() + Job())
            detached=scope
            nested=scope.async(start=CoroutineStart.UNDISPATCHED) { runCatching { a.close() } }
            immediate=checkNotNull(nested).isCompleted
        }
        try {
            a.close()
            val result=checkNotNull(nested).await()
            assertTrue(immediate,"nested ancestor close waited on its own release")
            assertIs<LifecycleViolation>(result.exceptionOrNull())
            assertEquals(1,rawA.count("close"))
            assertEquals(1,rawB.count("push"))
        } finally {
            detached?.cancel()
            b.close()
        }
    }

    @Test fun nestedNativeClosePreservesAncestorOfDifferentClose() = runTest {
        val rawA=ControlledSession()
        val rawB=ControlledSession()
        val a=ManagedSession(rawA)
        val b=ManagedSession(rawB)
        rawA.pushCallback = { b.close() }
        rawB.closeCallback = {
            coroutineScope {
                val child=async(start=CoroutineStart.UNDISPATCHED) { runCatching { a.finish() } }
                if (!child.isCompleted) { child.cancelAndJoin(); fail("B.close lost A ancestry") }
                assertIs<LifecycleViolation>(child.await().exceptionOrNull())
            }
        }
        a.push(pcm)
        assertEquals(1,rawB.count("close"))
        assertEquals(0,rawA.count("finish"))
        a.close()
    }

    @Test fun nestedOwnerLeaseRetainsAncestorsAndDisposalRejectsSelfClose() = runTest {
        lateinit var ownerA: SessionOwner
        val rawA = ControlledSession()
        val rawB = ControlledSession()
        val ownerB = SessionOwner(ControlledTransport(listOf(rawB)))
        var disposeAttempt: Deferred<Result<Unit>>? = null
        var detached: CoroutineScope? = null
        var immediate = false
        ownerA = SessionOwner(ControlledTransport(listOf(rawA))) {
            // Keep the disposal marker for this bounded test; do not await
            // a potentially broken self-close from inside disposal.
            val scope = CoroutineScope(currentCoroutineContext() + Job())
            detached = scope
            disposeAttempt = scope.async(start=CoroutineStart.UNDISPATCHED) {
                runCatching { ownerA.close() }
            }
            immediate = checkNotNull(disposeAttempt).isCompleted
        }
        ownerA.withSession(req) {
            ownerB.withSession(req) {
                // Existing LeaseContext must retain both owners.
                assertFailsWith<LifecycleViolation> { ownerA.close() }
                assertFailsWith<LifecycleViolation> { ownerB.close() }
            }
            ownerB.close()
            assertEquals(1,rawB.count("close"))
            assertEquals(0,rawA.count("close"))
        }
        try {
            ownerA.close()
            val result = checkNotNull(disposeAttempt).await()
            assertTrue(immediate,"disposal self-close waited on itself")
            assertIs<LifecycleViolation>(result.exceptionOrNull())
            assertEquals(1,rawA.count("close"))
        } finally {
            detached?.cancel()
        }
    }

    @Test fun protocolFailuresNeverProduceFalseDrained() = runTest {
        for ((finish, packet) in listOf(
            false to TransportRead.Drained,
            true to TransportRead.AwaitingInput,
            false to TransportRead.FileUnits(emptyList()),
        )) {
            val raw=ControlledSession().apply { reads.add(packet) }
            val s=ManagedSession(raw)
            if (finish) s.finish() else s.push(pcm)
            val e=assertFailsWith<TransportFailure> { s.next() }
            assertEquals(TransportFailureKind.PROTOCOL,e.kind)
            assertEquals(SessionState.FAILED,s.state.value)
            s.close()
        }
    }
}
