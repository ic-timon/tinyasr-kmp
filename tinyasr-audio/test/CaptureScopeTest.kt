package io.github.ictimon.tinyasr.audio

import kotlinx.coroutines.*
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.*
import kotlinx.coroutines.test.*
import io.github.ictimon.tinyasr.PcmChunk
import kotlin.test.*

/** Synthetic PCM only. Never open a real device or request OS permission. */
private class FakeBackend : CaptureBackend {
    override var capabilities = CaptureCapabilities(CaptureSupport.Available, AuthorizationPath.HostPermission)
    var observed = AccessSnapshot(PermissionObservation.Granted)
    var inspectCalls=0
    var prepareCalls=0
    var starts=0
    var abandons=0
    var stops=0
    var releases=0
    var preparedLive=false
    var reject:CaptureFault?=null
    var startFault:CaptureFault?=null
    var beforeStart:suspend () -> Unit = {}
    var beforeStop:suspend () -> Unit = {}
    var beforeRelease:suspend () -> Unit = {}
    val session=FakeSession()
    override suspend fun inspect(): AccessSnapshot { inspectCalls++; return observed }
    override suspend fun prepare(request: MicrophoneRequest): Preparation {
        prepareCalls++
        reject?.let { return Preparation.Rejected(it,observed) }
        preparedLive=true
        return Preparation.Prepared(object:PreparedCapture {
            override suspend fun start(): CaptureBackendSession {
                starts++; beforeStart()
                startFault?.let { throw CaptureException(it) }
                preparedLive=false
                return session
            }
            override suspend fun abandon() { abandons++; preparedLive=false }
        })
    }
    inner class FakeSession:CaptureBackendSession {
        private val queue=Channel<PcmChunk>(capacity=4)
        override val chunks=queue.receiveAsFlow()
        override val faults=MutableStateFlow<CaptureFault?>(null)
        fun emit(first:Long,vararg samples:Float) { check(queue.trySend(PcmChunk.copyOf(first,samples)).isSuccess) }
        fun eof() { queue.close() }
        override suspend fun stopProducer() { stops++; beforeStop(); queue.close() }
        override suspend fun close() { releases++; queue.cancel(); beforeRelease() }
    }
}

@OptIn(ExperimentalCoroutinesApi::class)
class CaptureScopeTest {
    private suspend fun <T> MicrophoneHost.ready(block:suspend (AuthorizedMicrophoneConfig)->T):T =
        withAuthorization { block(assertIs<AuthorizationResult.Ready>(it).config) }

    @Test fun inspectDenialUnsupportedNeverStartsOrRetries() = runTest {
        val b=FakeBackend(); val host=MicrophoneHost(b)
        b.observed=AccessSnapshot(PermissionObservation.Denied,DeviceObservation.Unknown,false)
        assertEquals(PermissionObservation.Denied,host.inspect().permission)
        assertEquals(0,b.prepareCalls); assertEquals(0,b.starts)
        b.reject=CaptureFault.PermissionDenied
        host.withAuthorization { assertEquals(CaptureFault.PermissionDenied,assertIs<AuthorizationResult.Rejected>(it).reason) }
        assertEquals(1,b.prepareCalls); assertEquals(0,b.starts)
        b.capabilities=CaptureCapabilities(CaptureSupport.Unsupported,null)
        host.withAuthorization { assertEquals(CaptureFault.Unsupported,assertIs<AuthorizationResult.Rejected>(it).reason) }
        assertEquals(1,b.prepareCalls)
    }

    @Test fun preparedGrantSingleUseAndAbandonUnusedOrEscaped() = runTest {
        val b=FakeBackend(); val host=MicrophoneHost(b)
        val config=host.ready { assertTrue(b.preparedLive); it }
        assertEquals(1,b.abandons); assertFalse(b.preparedLive); assertEquals(0,b.starts)
        assertEquals(CaptureFault.ScopeExpired,assertFailsWith<CaptureException>{withMicrophone(config){}}.fault)
    }

    @Test fun normalStopFromCollectorDoesNotWaitForItAndDrainsTail() = runTest {
        val b=FakeBackend(); val host=MicrophoneHost(b); val seen=mutableListOf<Long>()
        host.ready { authorization ->
            withMicrophone(authorization) { mic ->
                assertEquals(CapturePhase.Recording,mic.state.value.phase)
                b.session.emit(0,0f,0.1f); b.session.emit(2,0.2f)
                mic.chunks.collect { chunk ->
                    seen+=chunk.firstFrame
                    if (seen.size==1) { mic.stop(); mic.stop(); assertEquals(CapturePhase.Draining,mic.state.value.phase) }
                }
                assertEquals(CaptureOutcome.Delivered(3),mic.state.value.outcome)
                mic.close(); mic.close()
                assertEquals(CaptureOutcome.Delivered(3),mic.state.value.outcome)
                assertEquals(CaptureFault.AlreadyConsumed,assertFailsWith<CaptureException>{mic.chunks.collect{}}.fault)
            }
            assertEquals(CaptureFault.AlreadyConsumed,assertFailsWith<CaptureException>{withMicrophone(authorization){}}.fault)
        }
        assertEquals(listOf(0L,2L),seen); assertEquals(1,b.starts); assertEquals(1,b.stops); assertEquals(1,b.releases)
    }

    @Test fun revokeWhileIdleOrCollectingAbortsAndNoAutomaticRestart() = runTest {
        repeat(2) { collect ->
            val b=FakeBackend(); val host=MicrophoneHost(b)
            val failure=assertFailsWith<CaptureException> {
                host.ready { config ->
                    withMicrophone(config) { mic ->
                        val reader=if(collect==1) async(start=CoroutineStart.UNDISPATCHED) {
                            assertEquals(CaptureFault.PermissionRevoked,assertFailsWith<CaptureException>{mic.chunks.collect{}}.fault)
                        } else null
                        b.session.faults.value=CaptureFault.PermissionRevoked
                        runCurrent()
                        assertEquals(CaptureOutcome.Aborted(CaptureFault.PermissionRevoked),mic.state.value.outcome)
                        reader?.await()
                    }
                }
            }
            assertEquals(CaptureFault.PermissionRevoked,failure.fault)
            assertEquals(1,b.prepareCalls); assertEquals(1,b.starts); assertEquals(1,b.releases)
        }
    }

    @Test fun startRecheckFailureAndCancellationRelease() = runTest {
        val b=FakeBackend(); val host=MicrophoneHost(b)
        b.startFault=CaptureFault.HostInactive
        host.ready { config ->
            assertEquals(CaptureFault.HostInactive,assertFailsWith<CaptureException>{withMicrophone(config){}}.fault)
        }
        assertEquals(1,b.abandons); assertEquals(1,b.starts); assertEquals(0,b.releases)
        val c=FakeBackend(); val granted=CompletableDeferred<Unit>(); val proceed=CompletableDeferred<Unit>()
        c.beforeStart={granted.complete(Unit); proceed.await()}
        val task=launch { MicrophoneHost(c).ready{withMicrophone(it){error("cancelled start returned")}} }
        granted.await(); task.cancel(); proceed.complete(Unit); task.join()
        assertTrue(task.isCancelled); assertEquals(1,c.releases); assertEquals(0,c.abandons)
    }

    @Test fun sourceCancellationOrConsumerFailureAbortsAndDoesNotReportDelivered() = runTest {
        val b=FakeBackend(); val host=MicrophoneHost(b)
        var mic:Microphone?=null
        val task=launch { host.ready{withMicrophone(it){ capture->mic=capture; capture.chunks.collect{} }} }
        runCurrent(); task.cancelAndJoin()
        assertEquals(1,b.releases); assertIs<CaptureOutcome.Aborted>(checkNotNull(mic).state.value.outcome)
        val c=FakeBackend()
        assertFailsWith<IllegalStateException>{
            MicrophoneHost(c).ready { withMicrophone(it){capture->
                c.session.emit(0,0f)
                capture.chunks.collect { error("consumer failed") }
            } }
        }
        assertEquals(1,c.releases)
    }

    @Test fun explicitOpenAttemptPermissionUnknownIsNotGrantedAndCanFailUnavailable() = runTest {
        val b=FakeBackend()
        b.capabilities=CaptureCapabilities(CaptureSupport.Unknown,AuthorizationPath.ExplicitOpenAttempt)
        b.observed=AccessSnapshot(PermissionObservation.Unknown,DeviceObservation.Unknown)
        b.startFault=CaptureFault.DeviceUnavailable
        val host=MicrophoneHost(b)
        assertEquals(PermissionObservation.Unknown,host.inspect().permission)
        assertEquals(0,b.prepareCalls)
        host.ready {
            assertEquals(CaptureFault.DeviceUnavailable,assertFailsWith<CaptureException>{withMicrophone(it){}}.fault)
        }
        assertEquals(1,b.prepareCalls); assertEquals(1,b.starts); assertEquals(1,b.abandons)
    }

    @Test fun cancelledPendingPromptingPreparationDisposesLateResource() = runTest {
        var late: (() -> Unit)?=null
        var calls=0
        var closed=0
        val backend=object:CaptureBackend {
            override val capabilities=CaptureCapabilities(CaptureSupport.Available,AuthorizationPath.PrepareStream)
            override suspend fun inspect()=AccessSnapshot(PermissionObservation.NotDetermined)
            override suspend fun prepare(request:MicrophoneRequest):Preparation =
                suspendCancellableCoroutine { continuation ->
                    calls++
                    // Backend test double owns the eventual stream callback.
                    // Even a canceled permission promise can resolve late.
                    late={
                        val permit=object:PreparedCapture {
                            override suspend fun start():CaptureBackendSession=error("cancelled authorization started")
                            override suspend fun abandon(){closed++}
                        }
                        continuation.resume(Preparation.Prepared(permit),onCancellation={ _,_,_ -> closed++ })
                    }
                }
        }
        val task=launch { MicrophoneHost(backend).withAuthorization { error("cancelled grant returned") } }
        runCurrent(); task.cancelAndJoin()
        checkNotNull(late)()
        runCurrent()
        assertEquals(1,calls); assertEquals(1,closed)
    }

    @Test fun repeatedCollectionCannotAbortFirstAndStopCloseRaceIsBounded() = runTest {
        val b=FakeBackend()
        val entered=CompletableDeferred<Unit>(); val proceed=CompletableDeferred<Unit>()
        b.beforeStop={entered.complete(Unit);proceed.await()}
        assertEquals(CaptureFault.ClosedBeforeEof,assertFailsWith<CaptureException>{
            MicrophoneHost(b).ready { config ->
                withMicrophone(config) { mic ->
                    val reader=async(start=CoroutineStart.UNDISPATCHED) {
                        assertFailsWith<CaptureException>{mic.chunks.collect{}}
                    }
                    assertEquals(CaptureFault.AlreadyConsumed,assertFailsWith<CaptureException>{mic.chunks.collect{}}.fault)
                    val stopping=launch(start=CoroutineStart.UNDISPATCHED){mic.stop()}
                    entered.await()
                    val closing=launch(start=CoroutineStart.UNDISPATCHED){mic.close()}
                    assertFalse(closing.isCompleted)
                    proceed.complete(Unit)
                    stopping.join(); closing.join(); reader.await()
                    assertEquals(CaptureOutcome.Aborted(CaptureFault.ClosedBeforeEof),mic.state.value.outcome)
                }
            }
        }.fault)
        assertEquals(1,b.stops); assertEquals(1,b.releases)
    }

    @Test fun cancellationBeforeCollectionIsAbortNotDelivered() = runTest {
        val b=FakeBackend(); var mic:Microphone?=null
        val started=CompletableDeferred<Unit>()
        val task=launch { MicrophoneHost(b).ready{withMicrophone(it){capture->
            mic=capture; started.complete(Unit); awaitCancellation()
        }} }
        started.await();task.cancelAndJoin()
        assertEquals(CaptureOutcome.Aborted(CaptureFault.Cancelled),checkNotNull(mic).state.value.outcome)
        assertEquals(1,b.releases)
    }

    @Test fun returningWithoutCollectionAbortsNotSuccess() = runTest {
        val b=FakeBackend(); var mic:Microphone?=null
        assertEquals(CaptureFault.ClosedBeforeEof,assertFailsWith<CaptureException> {
            MicrophoneHost(b).ready { withMicrophone(it){capture->
                mic=capture
                // Stopping alone is not a delivered recording or ASR success.
                capture.stop()
            } }
        }.fault)
        assertEquals(CaptureOutcome.Aborted(CaptureFault.ClosedBeforeEof),checkNotNull(mic).state.value.outcome)
        assertEquals(1,b.stops); assertEquals(1,b.releases)
    }

    @Test fun invalidContinuityAndUnexpectedEofNeverSucceed() = runTest {
        for (gap in listOf(true,false)) {
            val b=FakeBackend()
            val failure=assertFailsWith<CaptureException> {
                MicrophoneHost(b).ready { withMicrophone(it){ mic ->
                    if(gap) b.session.emit(3,0f)
                    else b.session.eof()
                    mic.chunks.collect{}
                } }
            }
            assertEquals(if(gap) CaptureFault.InvalidPcm else CaptureFault.UnexpectedEnd,failure.fault)
            assertEquals(1,b.releases)
        }
    }
    @Test fun revokeDuringReleaseWinsBeforeTerminalCommit() = runTest {
        val b=FakeBackend(); val entered=CompletableDeferred<Unit>(); val proceed=CompletableDeferred<Unit>()
        b.beforeRelease={entered.complete(Unit);proceed.await()}
        var capture:Microphone?=null
        val task=async {
            assertFailsWith<CaptureException> {
                MicrophoneHost(b).ready { withMicrophone(it) { mic ->
                    capture=mic; mic.stop(); mic.chunks.collect{}
                } }
            }.fault
        }
        entered.await()
        b.session.faults.value=CaptureFault.PermissionRevoked
        runCurrent()
        assertEquals(CaptureOutcome.Aborted(CaptureFault.PermissionRevoked),capture!!.state.value.outcome)
        proceed.complete(Unit)
        assertEquals(CaptureFault.PermissionRevoked,task.await())
        assertEquals(1,b.releases)
    }

    @Test fun ownerCancellationDuringReleaseCannotDeliver() = runTest {
        val b=FakeBackend(); val entered=CompletableDeferred<Unit>(); val proceed=CompletableDeferred<Unit>()
        b.beforeRelease={entered.complete(Unit);proceed.await()}
        var capture:Microphone?=null
        val task=launch {
            MicrophoneHost(b).ready { withMicrophone(it) { mic ->
                capture=mic; mic.stop(); mic.chunks.collect{}
                error("cancelled EOF returned")
            } }
        }
        entered.await();task.cancel();proceed.complete(Unit);task.join()
        assertTrue(task.isCancelled)
        assertEquals(CaptureOutcome.Aborted(CaptureFault.Cancelled),capture!!.state.value.outcome)
        assertEquals(1,b.releases)
    }

    @Test fun explicitCloseDuringReleaseWinsBeforeTerminalCommit() = runTest {
        val b=FakeBackend(); val entered=CompletableDeferred<Unit>();val proceed=CompletableDeferred<Unit>()
        b.beforeRelease={entered.complete(Unit);proceed.await()}
        var capture:Microphone?=null
        val task=async {
            assertFailsWith<CaptureException> {
                MicrophoneHost(b).ready { withMicrophone(it) { mic ->
                    capture=mic; mic.stop(); mic.chunks.collect{}
                } }
            }.fault
        }
        entered.await()
        val close=launch(start=CoroutineStart.UNDISPATCHED){capture!!.close()}
        assertEquals(CaptureOutcome.Aborted(CaptureFault.ClosedBeforeEof),capture!!.state.value.outcome)
        assertEquals(CaptureRelease.Releasing,capture!!.state.value.release)
        assertFalse(close.isCompleted)
        proceed.complete(Unit);close.join()
        assertEquals(CaptureFault.ClosedBeforeEof,task.await())
        assertEquals(CaptureRelease.Released,capture!!.state.value.release)
        capture!!.close(); assertEquals(1,b.releases)
    }

    @Test fun copiedAuthorizationContextCannotBeClaimedByDetachedJobButChildCan() = runTest {
        val b=FakeBackend()
        MicrophoneHost(b).ready { config ->
            val detached=SupervisorJob()
            try {
                val attempt=CoroutineScope(currentCoroutineContext().minusKey(Job)+detached).async {
                    assertFailsWith<CaptureException>{withMicrophone(config){error("detached grant accepted")}}.fault
                }
                assertEquals(CaptureFault.ScopeExpired,attempt.await())
                assertEquals(0,b.starts)
            } finally { detached.cancelAndJoin() }
            coroutineScope {
                async { withMicrophone(config) { mic -> mic.stop();mic.chunks.collect{}
                    assertEquals(CaptureOutcome.Delivered(0),mic.state.value.outcome)
                } }.await()
            }
            assertEquals(CaptureFault.AlreadyConsumed,assertFailsWith<CaptureException>{withMicrophone(config){}}.fault)
        }
        assertEquals(1,b.starts);assertEquals(1,b.releases)
    }

    @Test fun failedReleaseCannotDeliverAndIsNotRetried() = runTest {
        val b=FakeBackend(); var capture:Microphone?=null
        b.beforeRelease={error("release failed")}
        assertFailsWith<IllegalStateException> {
            MicrophoneHost(b).ready { withMicrophone(it) { mic ->
                capture=mic;mic.stop();mic.chunks.collect{}
            } }
        }
        assertEquals(CaptureOutcome.Aborted(CaptureFault.BackendFailure),capture!!.state.value.outcome)
        assertEquals(CaptureRelease.Failed,capture!!.state.value.release)
        assertFailsWith<IllegalStateException>{capture!!.close()} // same failure, no retry
        assertEquals(1,b.releases)
    }

    @Test fun convenienceActionHasSameAuthorizationAndLifecycle() = runTest {
        val b=FakeBackend();val host=MicrophoneHost(b)
        host.withMicrophone { mic ->
            mic.stop();mic.chunks.collect{}
            assertEquals(CaptureOutcome.Delivered(0),mic.state.value.outcome)
        }
        assertEquals(1,b.prepareCalls);assertEquals(1,b.starts);assertEquals(1,b.releases)
        val denied=FakeBackend().apply { reject=CaptureFault.PermissionDenied }
        assertEquals(CaptureFault.PermissionDenied,assertFailsWith<CaptureException> {
            MicrophoneHost(denied).withMicrophone { error("denied capture entered") }
        }.fault)
        assertEquals(1,denied.prepareCalls);assertEquals(0,denied.starts)
    }

    @Test fun collectorOnlyCancellationDuringReleaseCannotDeliver() = runTest {
        val b=FakeBackend();val entered=CompletableDeferred<Unit>();val proceed=CompletableDeferred<Unit>()
        b.beforeRelease={entered.complete(Unit);proceed.await()}
        assertEquals(CaptureFault.Cancelled,assertFailsWith<CaptureException> {
            MicrophoneHost(b).ready { withMicrophone(it) { mic ->
                mic.stop()
                val reader=launch { mic.chunks.collect{} }
                entered.await();reader.cancel();proceed.complete(Unit);reader.join()
                assertTrue(currentCoroutineContext().isActive)
                assertEquals(CaptureOutcome.Aborted(CaptureFault.Cancelled),mic.state.value.outcome)
            } }
        }.fault)
        assertEquals(1,b.releases)
    }

    @Test fun revokedDuringFailingReleaseRetainsOriginalFault() = runTest {
        val b=FakeBackend();val entered=CompletableDeferred<Unit>();val proceed=CompletableDeferred<Unit>()
        b.beforeRelease={entered.complete(Unit);proceed.await();error("release failed")}
        var capture:Microphone?=null
        val task=async {
            assertFailsWith<CaptureException> {
                MicrophoneHost(b).ready { withMicrophone(it) { mic ->
                    capture=mic;mic.stop();mic.chunks.collect{}
                } }
            }
        }
        entered.await();b.session.faults.value=CaptureFault.PermissionRevoked;runCurrent()
        proceed.complete(Unit)
        val failure=task.await()
        assertEquals(CaptureFault.PermissionRevoked,failure.fault)
        assertTrue(failure.suppressedExceptions.any{it.message=="release failed"})
        assertEquals(CaptureOutcome.Aborted(CaptureFault.PermissionRevoked),capture!!.state.value.outcome)
        assertEquals(1,b.releases)
    }

    @Test fun detachedOnlyAttemptAbandonsUnusedPermitAndWithContextChildIsValid() = runTest {
        val b=FakeBackend()
        MicrophoneHost(b).ready { config ->
            val detached=SupervisorJob()
            try {
                val action=CoroutineScope(currentCoroutineContext().minusKey(Job)+detached).async {
                    assertFailsWith<CaptureException> { withMicrophone(config){} }.fault
                }
                assertEquals(CaptureFault.ScopeExpired,action.await())
            } finally { detached.cancelAndJoin() }
        }
        assertEquals(0,b.starts);assertEquals(1,b.abandons)
        val c=FakeBackend()
        MicrophoneHost(c).ready { config ->
            withContext(CoroutineName("structured-child")) {
                withMicrophone(config) { mic -> mic.stop();mic.chunks.collect{} }
            }
        }
        assertEquals(1,c.starts);assertEquals(1,c.releases)
    }

    @Test fun ownerCancellationAfterRevocationDuringReleaseKeepsCancellationAndStickyFault() = runTest {
        coroutineScope {
            val b=FakeBackend(); val entered=CompletableDeferred<Unit>(); val proceed=CompletableDeferred<Unit>()
            b.beforeRelease={entered.complete(Unit);proceed.await()}
            var capture:Microphone?=null;var thrown:Throwable?=null
            val siblingGo=CompletableDeferred<Unit>()
            val other=FakeBackend()
            // Separate recording in the very same non-supervisor scope.
            val unrelated=async {
                MicrophoneHost(other).ready { withMicrophone(it) { mic ->
                    siblingGo.await()
                    mic.stop();mic.chunks.collect{}
                    mic.state.value.outcome
                } }
            }
            val task=launch {
                try {
                    MicrophoneHost(b).ready { withMicrophone(it) { mic ->
                        capture=mic; mic.stop();mic.chunks.collect{}
                        error("aborted EOF returned")
                    } }
                } catch (failure:Throwable) { thrown=failure;throw failure }
            }
            entered.await()
            b.session.faults.value=CaptureFault.PermissionRevoked;runCurrent()
            assertEquals(CaptureOutcome.Aborted(CaptureFault.PermissionRevoked),capture!!.state.value.outcome)
            task.cancel(CancellationException("owner user cancel"));proceed.complete(Unit);task.join()
            assertIs<CancellationException>(thrown)
            assertEquals(CaptureOutcome.Aborted(CaptureFault.PermissionRevoked),capture!!.state.value.outcome)
            assertEquals(CaptureRelease.Released,capture!!.state.value.release)
            assertEquals(1,b.releases)
            assertTrue(currentCoroutineContext().isActive)
            siblingGo.complete(Unit)
            assertEquals(CaptureOutcome.Delivered(0),unrelated.await())
            assertEquals(1,other.releases)
        }
    }

    @Test fun ownerCancellationAfterExplicitCloseDuringReleaseKeepsCancellationAndStickyFault() = runTest {
        val b=FakeBackend(); val entered=CompletableDeferred<Unit>(); val proceed=CompletableDeferred<Unit>()
        b.beforeRelease={entered.complete(Unit);proceed.await()}
        var capture:Microphone?=null;var thrown:Throwable?=null
        val task=launch {
            try {
                MicrophoneHost(b).ready { withMicrophone(it) { mic ->
                    capture=mic;mic.stop();mic.chunks.collect{}
                    error("aborted EOF returned")
                } }
            } catch (failure:Throwable) { thrown=failure;throw failure }
        }
        entered.await()
        val closer=launch(start=CoroutineStart.UNDISPATCHED){capture!!.close()}
        assertEquals(CaptureOutcome.Aborted(CaptureFault.ClosedBeforeEof),capture!!.state.value.outcome)
        task.cancel(CancellationException("owner user cancel"));proceed.complete(Unit)
        task.join();closer.join()
        assertIs<CancellationException>(thrown)
        assertEquals(CaptureOutcome.Aborted(CaptureFault.ClosedBeforeEof),capture!!.state.value.outcome)
        assertEquals(CaptureRelease.Released,capture!!.state.value.release)
        assertEquals(1,b.releases)
    }

    @Test fun cancelledCollectorDoesNotFailNonSupervisorSiblingWhenAbortAlreadyWon() = runTest {
        for (revoked in listOf(true,false)) {
            val b=FakeBackend(); val entered=CompletableDeferred<Unit>(); val proceed=CompletableDeferred<Unit>()
            b.beforeRelease={entered.complete(Unit);proceed.await()}
            val original=if(revoked) CaptureFault.PermissionRevoked else CaptureFault.ClosedBeforeEof
            var capture:Microphone?=null;var thrown:Throwable?=null
            val siblingGo=CompletableDeferred<Unit>();var siblingCompleted=false
            val failure=assertFailsWith<CaptureException> {
                MicrophoneHost(b).ready { withMicrophone(it) { mic ->
                    capture=mic
                    coroutineScope {
                        val sibling=launch { siblingGo.await(); ensureActive();siblingCompleted=true }
                        mic.stop()
                        val reader=launch {
                            try { mic.chunks.collect{};error("aborted EOF returned") }
                            catch (failure:Throwable) { thrown=failure;throw failure }
                        }
                        entered.await()
                        val closer=if(revoked) {
                            b.session.faults.value=original;runCurrent();null
                        } else launch(start=CoroutineStart.UNDISPATCHED){mic.close()}
                        assertEquals(CaptureOutcome.Aborted(original),mic.state.value.outcome)
                        reader.cancel(CancellationException("collector user cancel"));proceed.complete(Unit)
                        reader.join();closer?.join()
                        assertIs<CancellationException>(thrown)
                        assertTrue(currentCoroutineContext().isActive)
                        siblingGo.complete(Unit);sibling.join()
                        assertTrue(siblingCompleted)
                    }
                } }
            }
            assertEquals(original,failure.fault)
            assertEquals(CaptureOutcome.Aborted(original),capture!!.state.value.outcome)
            assertEquals(CaptureRelease.Released,capture!!.state.value.release)
            assertEquals(1,b.releases)
        }
    }

    @Test fun cancelledCollectorDuringFailedRevokedReleaseKeepsMemoizedFailure() = runTest {
        val b=FakeBackend();val entered=CompletableDeferred<Unit>();val proceed=CompletableDeferred<Unit>()
        val sentinel=IllegalStateException("sentinel release failure")
        b.beforeRelease={entered.complete(Unit);proceed.await();throw sentinel}
        var capture:Microphone?=null;var thrown:Throwable?=null
        val task=launch {
            try {
                MicrophoneHost(b).ready { withMicrophone(it) { mic ->
                    capture=mic;mic.stop();mic.chunks.collect{}
                } }
            } catch (failure:Throwable) { thrown=failure;throw failure }
        }
        entered.await();b.session.faults.value=CaptureFault.PermissionRevoked;runCurrent()
        task.cancel(CancellationException("user cancel"));proceed.complete(Unit);task.join()
        val cancelled=assertIs<CancellationException>(thrown)
        // Recovery across coroutine boundaries may wrap exceptions and lose
        // suppressed diagnostics. Never attach the identical reference twice.
        val sameReferenceCount=cancelled.suppressedExceptions.count{it===sentinel}
        assertTrue(sameReferenceCount<=1)
        println("direct cancellation sentinel-reference count: " + sameReferenceCount)
        assertEquals(CaptureOutcome.Aborted(CaptureFault.PermissionRevoked),capture!!.state.value.outcome)
        assertEquals(CaptureRelease.Failed,capture!!.state.value.release)
        assertEquals("sentinel release failure",assertFailsWith<IllegalStateException>{capture!!.close()}.message)
        assertEquals(1,b.releases)
    }

    @Test fun downstreamExceptionStaysPrimaryWhenCollectorCancelledDuringCleanup() = runTest {
        val b=FakeBackend();val entered=CompletableDeferred<Unit>();val proceed=CompletableDeferred<Unit>()
        b.beforeRelease={entered.complete(Unit);proceed.await()}
        val sentinel=IllegalArgumentException("downstream sentinel")
        var thrown:Throwable?=null
        assertEquals(CaptureFault.ConsumerFailed,assertFailsWith<CaptureException> {
            MicrophoneHost(b).ready { withMicrophone(it) { mic ->
                supervisorScope {
                    b.session.emit(0,0f)
                    val reader=async {
                        try { mic.chunks.collect{throw sentinel} }
                        catch (failure:Throwable) { thrown=failure;throw failure }
                    }
                    entered.await();reader.cancel();proceed.complete(Unit)
                    runCatching { reader.await() }
                    assertEquals("downstream sentinel",assertIs<IllegalArgumentException>(thrown).message)
                    assertEquals(CaptureOutcome.Aborted(CaptureFault.ConsumerFailed),mic.state.value.outcome)
                }
            } }
        }.fault)
        assertEquals(1,b.releases)
    }

    @Test fun genuinePublicCaptureExceptionStaysPrimaryWhenOwnerCancelsDuringCleanup() = runTest {
        // Verify both the actual PCM consumer and a direct user block throw.
        for (fromCollector in listOf(true,false)) supervisorScope {
            val b=FakeBackend();val entered=CompletableDeferred<Unit>();val proceed=CompletableDeferred<Unit>()
            b.beforeRelease={entered.complete(Unit);proceed.await()}
            val sentinel=CaptureException(CaptureFault.DeviceBusy)
            var thrown:Throwable?=null;var capture:Microphone?=null
            val task=async {
                try {
                    MicrophoneHost(b).ready { withMicrophone(it) { mic ->
                        capture=mic
                        if (fromCollector) {
                            b.session.emit(0,0f)
                            mic.chunks.collect{throw sentinel}
                        } else throw sentinel
                    } }
                } catch (failure:Throwable) { thrown=failure;throw failure }
            }
            entered.await()
            assertEquals(CaptureOutcome.Aborted(CaptureFault.ConsumerFailed),capture!!.state.value.outcome)
            task.cancel(CancellationException("owner user cancel"));proceed.complete(Unit)
            runCatching { task.await() }
            // Direct catch at the full host/scope boundary: no wrapper or
            // conversion to cancellation, even though public types coincide.
            assertSame(sentinel,thrown)
            assertEquals(CaptureFault.DeviceBusy,assertIs<CaptureException>(thrown).fault)
            assertEquals(CaptureOutcome.Aborted(CaptureFault.ConsumerFailed),capture!!.state.value.outcome)
            assertEquals(CaptureRelease.Released,capture!!.state.value.release)
            assertEquals(1,b.releases)
        }
    }

    @Test fun captureExceptionRethrownFromDownstreamStillHasDownstreamProvenance() = runTest {
        supervisorScope {
            val b=FakeBackend();val entered=CompletableDeferred<Unit>();val proceed=CompletableDeferred<Unit>()
            b.beforeRelease={entered.complete(Unit);proceed.await()}
            var fromDownstream:CaptureException?=null;var thrown:Throwable?=null;var capture:Microphone?=null
            val task=async {
                try {
                    MicrophoneHost(b).ready { withMicrophone(it) { mic ->
                        capture=mic;b.session.emit(0,0f)
                        mic.chunks.collect {
                            // This exception was generated by the very same
                            // capture's duplicate admission, but comes out of
                            // arbitrary downstream code, not the outer flow.
                            try { mic.chunks.collect{} }
                            catch (failure:CaptureException) { fromDownstream=failure;throw failure }
                        }
                    } }
                } catch (failure:Throwable) { thrown=failure;throw failure }
            }
            entered.await()
            assertEquals(CaptureOutcome.Aborted(CaptureFault.ConsumerFailed),capture!!.state.value.outcome)
            task.cancel(CancellationException("owner user cancel"));proceed.complete(Unit)
            runCatching{task.await()}
            assertEquals(CaptureFault.AlreadyConsumed,fromDownstream!!.fault)
            assertSame(fromDownstream,thrown)
            assertEquals(CaptureOutcome.Aborted(CaptureFault.ConsumerFailed),capture!!.state.value.outcome)
            assertEquals(CaptureRelease.Released,capture!!.state.value.release)
            assertEquals(1,b.releases)
        }
    }

}
