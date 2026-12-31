package io.github.ictimon.tinyasr.audio.proposal

import kotlinx.coroutines.*
import kotlinx.coroutines.flow.*
import kotlin.test.*
import kotlin.concurrent.atomics.*
import kotlin.time.TimeSource
import kotlin.time.TimeMark
import kotlin.time.Duration
import kotlin.time.Duration.Companion.nanoseconds

@OptIn(ExperimentalAtomicApi::class)
class MacBackendTest {
    private class Host:MacHostAccess {
        override val snapshot=MutableStateFlow(MacAccess(PermissionObservation.Granted,true))
        var requests=0
        override suspend fun requestForUserAction():MacAccess {requests++;return snapshot.value}
    }
    private class Calls(private val fake:DesktopCalls=desktopHarnessCalls()):MacCalls {
        val prepares=AtomicInt(0);val starts=AtomicInt(0);val closes=AtomicInt(0)
        val closed=CompletableDeferred<Unit>()
        val closeEntered=CompletableDeferred<Unit>()
        var closeBarrier:CompletableDeferred<Unit>?=null
        var closeNativeFault:Int?=null
        var startFailure:Throwable?=null
        var abortFailure:Throwable?=null
        var closeFailure:Throwable?=null
        val aborts=AtomicInt(0)
        var acquiredBarrier:CompletableDeferred<Unit>?=null
        val acquired=CompletableDeferred<Unit>()
        override fun version()=fake.version()
        override fun prepare(format:IntArray):Long {
            prepares.incrementAndFetch()
            val token=fake.create(48000,1,4096)
            if(token>0){format[0]=48000;format[1]=1;acquired.complete(Unit);acquiredBarrier?.let{runBlocking{it.await()}}}
            return token
        }
        override fun start(token:Long):Int {
            starts.incrementAndFetch()
            startFailure?.let{throw it}
            val r=fake.start(token)
            check(r==DesktopResult.OK)
            check(fake.pushFake(token,0,FloatArray(480){.125f},480)==DesktopResult.OK)
            return r
        }
        override fun read(token:Long,destination:FloatArray,metadata:LongArray)=fake.read(token,destination,metadata)
        override fun status(token:Long)=fake.status(token)
        override fun seal(token:Long)=fake.seal(token)
        override fun abort(token:Long,reason:Int):Int{
            aborts.incrementAndFetch();abortFailure?.let{throw it}
            return fake.abort(token,reason)
        }
        override fun close(token:Long,terminal:IntArray):Int {
            closes.incrementAndFetch()
            closeNativeFault?.let{fake.abort(token,it)}
            closeEntered.complete(Unit)
            closeBarrier?.let{runBlocking{it.await()}}
            val r=fake.close(token,terminal);closed.complete(Unit)
            closeFailure?.let{throw it};return r
        }
    }
    @Test fun actualRealLinkedBindingRejectsUnknownTokensWithoutOpening() {
        // Real JNI/static binding, only invalid IDs; no prepare/start with
        // valid token, no OS call or permission path.
        val calls=macHarnessCalls()
        assertEquals(1,calls.version())
        assertEquals(DesktopResult.STALE,calls.status(0))
        assertEquals(DesktopResult.STALE,calls.start(0))
        assertEquals(DesktopResult.STALE,calls.seal(0))
        assertEquals(DesktopResult.STALE,calls.abort(0,DesktopResult.ABORTED))
        val receipt=IntArray(1)
        assertEquals(DesktopResult.STALE,calls.close(0,receipt))
        assertEquals(DesktopResult.STALE,receipt[0])
        val meta=LongArray(2){99}
        assertEquals(DesktopResult.STALE,calls.read(0,FloatArray(2),meta))
        assertContentEquals(longArrayOf(0,0),meta)
    }
    @Test fun permissionSheetGrantRequiresFreshForegroundStart()=runBlocking{
        val host=MacForegroundPermission();val calls=Calls()
        host.focus(true);assertTrue(host.beginPermission())
        host.focus(false) // system dialogue or actual background: same safe rule
        assertTrue(host.permissionResult(PermissionObservation.Granted))
        assertFalse(host.explicitStart())
        val backend=MacCaptureBackend(host,calls)
        assertIs<Preparation.Rejected>(backend.prepare(MicrophoneRequest()))
        assertEquals(0,calls.prepares.load())
        host.focus(true)
        assertIs<Preparation.Rejected>(backend.prepare(MicrophoneRequest()))
        assertEquals(0,calls.prepares.load())
        assertTrue(host.explicitStart())
        MicrophoneHost(backend).withMicrophone { m->m.stop();m.chunks.collect() }
        assertEquals(1,calls.prepares.load());assertEquals(1,calls.closes.load())
        assertFalse(host.explicitStart())
    }
    @Test fun permissionRejectionsRemainTypedAcrossModalFocusAndScope()=runBlocking{
        val outcomes=listOf(
            PermissionObservation.Denied to CaptureFault.PermissionDenied,
            PermissionObservation.Restricted to CaptureFault.PermissionRestricted,
            PermissionObservation.Unknown to CaptureFault.PermissionUnknown,
            PermissionObservation.NotDetermined to CaptureFault.PermissionUndetermined,
            PermissionObservation.NotApplicable to CaptureFault.PermissionUnknown)
        for((permission,fault) in outcomes){
            val host=MacForegroundPermission();val calls=Calls()
            host.focus(true);assertTrue(host.beginPermission());host.focus(false)
            assertFalse(host.permissionResult(permission))
            val backend=MacCaptureBackend(host,calls)
            for(active in listOf(false,true)){
                host.focus(active)
                MicrophoneHost(backend).withAuthorization { result ->
                    val rejected=assertIs<AuthorizationResult.Rejected>(result)
                    assertEquals(fault,rejected.reason)
                    assertEquals(permission,rejected.observed.permission)
                }
                assertFalse(host.explicitStart())
                assertFalse(host.permissionResult(PermissionObservation.Granted))
                assertEquals(0,calls.prepares.load())
            }
            host.cancel();host.revoke()
            assertEquals(fault,assertIs<Preparation.Rejected>(backend.prepare(MicrophoneRequest())).reason)
            assertEquals(0,calls.prepares.load())
        }
    }
    @Test fun grantWithoutFreshStartStillScopeExpired()=runBlocking{
        val host=MacForegroundPermission();val calls=Calls()
        host.focus(true);assertTrue(host.beginPermission());assertTrue(host.permissionResult(PermissionObservation.Granted))
        MicrophoneHost(MacCaptureBackend(host,calls)).withAuthorization { result ->
            val rejected=assertIs<AuthorizationResult.Rejected>(result)
            assertEquals(CaptureFault.ScopeExpired,rejected.reason)
            assertEquals(PermissionObservation.Granted,rejected.observed.permission)
        }
        assertEquals(0,calls.prepares.load())
    }
    @Test fun lateGrantAfterCancelAndDenialNeverAcquire()=runBlocking{
        for(cancel in listOf(false,true)){
            val host=MacForegroundPermission();val calls=Calls()
            host.focus(true);assertTrue(host.beginPermission())
            if(cancel)host.cancel() else assertFalse(host.permissionResult(PermissionObservation.Denied))
            assertFalse(host.permissionResult(PermissionObservation.Granted))
            assertFalse(host.explicitStart())
            assertIs<Preparation.Rejected>(MacCaptureBackend(host,calls).prepare(MicrophoneRequest()))
            assertEquals(0,calls.prepares.load())
        }
    }
    @Test fun genuineFocusLossAfterStartIsNotPermissionDialogRelaxation()=runBlocking{
        val host=MacForegroundPermission();val calls=Calls()
        host.focus(true);assertTrue(host.beginPermission());assertTrue(host.permissionResult(PermissionObservation.Granted))
        assertTrue(host.explicitStart());host.focus(false);host.focus(true)
        val rejection=assertIs<Preparation.Rejected>(MacCaptureBackend(host,calls).prepare(MicrophoneRequest()))
        assertEquals(CaptureFault.HostInactive,rejection.reason);assertEquals(0,calls.prepares.load())
    }
    @Test fun denyNeverPreparesAndInspectNeverRequests()=runBlocking{
        val h=Host();val c=Calls();h.snapshot.value=MacAccess(PermissionObservation.Denied,true)
        val backend=MacCaptureBackend(h,c)
        assertEquals(PermissionObservation.Denied,backend.inspect().permission)
        assertEquals(0,h.requests)
        val r=backend.prepare(MicrophoneRequest())
        assertEquals(CaptureFault.PermissionDenied,assertIs<Preparation.Rejected>(r).reason)
        assertEquals(1,h.requests);assertEquals(0,c.prepares.load())
    }
    @Test fun explicitScopeDrainsThroughSameCommonResampler()=runBlocking {
        val h=Host();val c=Calls()
        var frames=0L
        var final:Microphone?=null
        MicrophoneHost(MacCaptureBackend(h,c)).withMicrophone { m->
            final=m
            m.stop()
            m.chunks.collect{frames+=it.frameCount}
        }
        assertEquals(160L,frames)
        assertEquals(CaptureOutcome.Delivered(160),final!!.state.value.outcome)
        assertEquals(CaptureRelease.Released,final!!.state.value.release)
        assertEquals(1,c.prepares.load());assertEquals(1,c.starts.load());assertEquals(1,c.closes.load())
    }
    @Test fun cancelledBlockingPrepareReleasesLateTokenNeverStarts()=runBlocking {
        val h=Host();val c=Calls();val unblock=CompletableDeferred<Unit>();c.acquiredBarrier=unblock
        val backend=MacCaptureBackend(h,c)
        val job=launch { backend.prepare(MicrophoneRequest()) }
        withTimeout(5000){c.acquired.await()}
        job.cancel();unblock.complete(Unit)
        withTimeout(5000){job.join();c.closed.await()}
        assertEquals(0,c.starts.load());assertEquals(1,c.closes.load())
    }

    @Test fun cancelledLatePrepareAbortThrowStillClosesExactlyOnce()=runBlocking {
        val h=Host();val c=Calls();val unblock=CompletableDeferred<Unit>();c.acquiredBarrier=unblock
        c.abortFailure=IllegalStateException("abort-failed")
        c.closeFailure=IllegalStateException("close-failed-after-release")
        val job=launch{MacCaptureBackend(h,c).prepare(MicrophoneRequest())}
        withTimeout(5000){c.acquired.await()}
        job.cancel();unblock.complete(Unit)
        withTimeout(5000){job.join();c.closed.await()}
        assertTrue(job.isCancelled)
        assertEquals(0,c.starts.load());assertEquals(1,c.aborts.load());assertEquals(1,c.closes.load())
    }
    @Test fun nativeStartFailureRetainsPrimaryAndBothCleanupFailures()=runBlocking {
        val h=Host();val c=Calls()
        c.startFailure=IllegalArgumentException("start-failed")
        c.abortFailure=IllegalStateException("abort-failed")
        c.closeFailure=IllegalStateException("close-failed-after-release")
        val failure=assertFailsWith<IllegalArgumentException>{MacCaptureBackend(h,c).prepare(MicrophoneRequest())}
        assertEquals("start-failed",failure.message)
        val abort=failure.suppressedExceptions.single()
        assertEquals("abort-failed",abort.message)
        assertEquals("close-failed-after-release",abort.suppressedExceptions.single().message)
        assertEquals(1,c.starts.load());assertEquals(1,c.aborts.load());assertEquals(1,c.closes.load())
    }
    @Test fun unclaimedDualFailureIsMemoizedAndCloseNotRepeated()=runBlocking {
        val h=Host();val c=Calls()
        c.abortFailure=IllegalStateException("abort-failed")
        c.closeFailure=IllegalStateException("close-failed-after-release")
        val permit=assertIs<Preparation.Prepared>(MacCaptureBackend(h,c).prepare(MicrophoneRequest())).permit
        repeat(2){
            val failure=assertFailsWith<IllegalStateException>{permit.abandon()}
            assertEquals("abort-failed",failure.message)
            assertEquals("close-failed-after-release",failure.suppressedExceptions.single().message)
        }
        assertEquals(1,c.aborts.load());assertEquals(1,c.closes.load())
    }


    @Test fun lateLatchedHostFaultDuringPhysicalReleaseCannotDeliver()=runBlocking {
        for(fault in listOf(CaptureFault.PermissionRevoked,CaptureFault.HostInactive)){
            val h=Host();val c=Calls();val proceed=CompletableDeferred<Unit>();c.closeBarrier=proceed
            var mic:Microphone?=null
            val task=async {
                assertFailsWith<CaptureException>{
                    MicrophoneHost(MacCaptureBackend(h,c)).withMicrophone { m->
                        mic=m;m.stop();m.chunks.collect()
                    }
                }.fault
            }
            try{
                withTimeout(5000){c.closeEntered.await()}
                assertEquals(CaptureRelease.Releasing,mic!!.state.value.release)
                h.snapshot.value=MacAccess(PermissionObservation.Granted,true,fault)
                proceed.complete(Unit)
                assertEquals(fault,withTimeout(5000){task.await()})
                assertEquals(CaptureOutcome.Aborted(fault),mic!!.state.value.outcome)
                assertEquals(CaptureRelease.Released,mic!!.state.value.release)
                assertEquals(1,c.closes.load());assertEquals(0,c.aborts.load())
            }finally{proceed.complete(Unit);task.cancelAndJoin()}
        }
    }

    @Test fun priorNativeFaultBeatsHostLatchDuringRelease()=runBlocking {
        val h=Host();val c=Calls();val proceed=CompletableDeferred<Unit>();c.closeBarrier=proceed
        c.closeNativeFault=DesktopResult.DEVICE_LOST
        var mic:Microphone?=null
        val task=async {
            assertFailsWith<CaptureException>{
                MicrophoneHost(MacCaptureBackend(h,c)).withMicrophone { m->
                    mic=m;m.stop();m.chunks.collect()
                }
            }.fault
        }
        try{
            withTimeout(5000){c.closeEntered.await()}
            h.snapshot.value=MacAccess(PermissionObservation.Granted,true,CaptureFault.HostInactive)
            proceed.complete(Unit)
            assertEquals(CaptureFault.DeviceLost,withTimeout(5000){task.await()})
            assertEquals(CaptureOutcome.Aborted(CaptureFault.DeviceLost),mic!!.state.value.outcome)
            assertEquals(1,c.closes.load())
        }finally{proceed.complete(Unit);task.cancelAndJoin()}
    }

    @Test fun hostLatchAfterReleaseSampleBeforeTerminalGateIsObserved()=runBlocking {
        val c=Calls()
        val grant=MacAccess(PermissionObservation.Granted,true)
        val latched=MacAccess(PermissionObservation.Granted,true,CaptureFault.HostInactive)
        val state=MutableStateFlow(grant)
        val postCloseReads=AtomicInt(0)
        val host=object:MacHostAccess{
            override val snapshot:StateFlow<MacAccess> = object:StateFlow<MacAccess> by state {
                override val value:MacAccess get() {
                    // The first post-close sample is still Granted.
                    // The next sample inside ScopedMicrophone terminal gate
                    // sees the latched host change; no native handle remains.
                    if(c.closed.isCompleted && postCloseReads.incrementAndFetch()>=2)return latched
                    return grant
                }
            }
            override suspend fun requestForUserAction()=grant
        }
        var mic:Microphone?=null
        val failure=assertFailsWith<CaptureException>{
            MicrophoneHost(MacCaptureBackend(host,c)).withMicrophone { m->
                mic=m;m.stop();m.chunks.collect()
            }
        }
        assertEquals(CaptureFault.HostInactive,failure.fault)
        assertEquals(CaptureOutcome.Aborted(CaptureFault.HostInactive),mic!!.state.value.outcome)
        assertTrue(postCloseReads.load()>=2)
        assertEquals(1,c.closes.load());assertEquals(0,c.aborts.load())
    }

    private class FakeClock:TimeSource{
        val nanos=AtomicLong(0)
        override fun markNow():TimeMark {
            val start=nanos.load()
            return object:TimeMark{
                override fun elapsedNow():Duration=(nanos.load()-start).nanoseconds
            }
        }
    }
    @Test fun exclusiveClaimRejectsElapsedDeadlineEvenWithHeldWatcher()=runBlocking {
        for(revoke in listOf(false,true)){
            val entered=CompletableDeferred<Unit>();val resume=CompletableDeferred<Unit>()
            val clock=FakeClock();val observations=AtomicInt(0)
            val grant=MacAccess(PermissionObservation.Granted,true)
            val state=MutableStateFlow(grant)
            val host=object:MacHostAccess{
                override val snapshot:StateFlow<MacAccess> = object:StateFlow<MacAccess> by state{
                    override val value:MacAccess get(){
                        // Three prepare observations, then hold eager watcher.
                        if(observations.incrementAndFetch()==4){entered.complete(Unit);runBlocking{resume.await()}}
                        return state.value
                    }
                }
                override suspend fun requestForUserAction()=grant
            }
            val c=Calls()
            val permit=assertIs<Preparation.Prepared>(MacCaptureBackend(host,c,clock).prepare(MicrophoneRequest())).permit
            try{
                withTimeout(5000){entered.await()}
                clock.nanos.store(1_150_000_000)
                if(revoke)state.value=MacAccess(PermissionObservation.Denied,true,CaptureFault.PermissionRevoked)
                val failure=withTimeout(5000){assertFailsWith<CaptureException>{permit.start()}}
                assertEquals(if(revoke)CaptureFault.PermissionRevoked else CaptureFault.ScopeExpired,failure.fault)
                assertEquals(1,c.closes.load());assertEquals(1,c.aborts.load())
            }finally{
                resume.complete(Unit);permit.abandon()
            }
            assertEquals(1,c.closes.load())
        }
    }


    @Test fun cancelledOwningJobWinsOverElapsedPermitDeadline()=runBlocking {
        val h=Host();val c=Calls();val clock=FakeClock()
        val permitReady=CompletableDeferred<Unit>()
        val verified=CompletableDeferred<Unit>()
        val caller=launch {
            val permit=assertIs<Preparation.Prepared>(
                MacCaptureBackend(h,c,clock).prepare(MicrophoneRequest())).permit
            try{
                permitReady.complete(Unit)
                awaitCancellation()
            }finally{
                withContext(NonCancellable){
                    assertFailsWith<CancellationException>{permit.start()}
                    permit.abandon()
                    verified.complete(Unit)
                }
            }
        }
        withTimeout(5000){permitReady.await()}
        clock.nanos.store(1_150_000_000)
        caller.cancel()
        withTimeout(5000){caller.join();verified.await()}
        assertEquals(1,c.closes.load())
    }

    @Test fun unclaimedPermitExpiresAndClosesOnce()=runBlocking {
        val h=Host();val c=Calls()
        val prepared=assertIs<Preparation.Prepared>(MacCaptureBackend(h,c).prepare(MicrophoneRequest()))
        withTimeout(5000){c.closed.await()}
        assertEquals(CaptureFault.ScopeExpired,assertFailsWith<CaptureException>{prepared.permit.start()}.fault)
        prepared.permit.abandon()
        assertEquals(1,c.closes.load())
    }
    @Test fun foregroundLossAfterTransferIsStickyAndReleasesWithoutDelivery()=runBlocking {
        val h=Host();val c=Calls();var mic:Microphone?=null
        val failure=assertFailsWith<CaptureException> {
          MicrophoneHost(MacCaptureBackend(h,c)).withMicrophone { m->
            mic=m
            // Host foreground grant is not a renewable authorization: even
            // when currently active again, terminal reason remains latched.
            h.snapshot.value=MacAccess(PermissionObservation.Granted,true,CaptureFault.HostInactive)
            withTimeout(5000){c.closed.await()}
            m.chunks.collect()
          }
        }
        assertEquals(CaptureFault.HostInactive,failure.fault)
        assertEquals(CaptureOutcome.Aborted(CaptureFault.HostInactive),mic!!.state.value.outcome)
        assertEquals(CaptureRelease.Released,mic!!.state.value.release)
        assertEquals(1,c.closes.load())
    }
    @Test fun revokedPreparedPermitNeverTransfers()=runBlocking {
        val h=Host();val c=Calls()
        val prepared=assertIs<Preparation.Prepared>(MacCaptureBackend(h,c).prepare(MicrophoneRequest()))
        h.snapshot.value=MacAccess(PermissionObservation.Denied,true)
        withTimeout(5000){c.closed.await()}
        assertFailsWith<CaptureException>{prepared.permit.start()}
        prepared.permit.abandon()
        assertEquals(1,c.closes.load())
    }
}
