package tinyasr.audio.proposal

import kotlinx.coroutines.*
import kotlinx.coroutines.flow.*
import kotlin.concurrent.atomics.*
import kotlin.time.TimeSource
import kotlin.time.Duration.Companion.seconds

/** Internal host delegate; passive snapshots are host supplied, never
 * queried automatically by this library. The actual app owns permission,
 * focus and foreground observation. No implicit authorization/re-request. */
internal data class MacAccess(val permission:PermissionObservation,val foreground:Boolean,
    val terminal:CaptureFault?=null) {
    fun fault():CaptureFault? = when {
        terminal!=null -> terminal
        !foreground -> CaptureFault.HostInactive
        permission==PermissionObservation.Granted -> null
        permission==PermissionObservation.Denied -> CaptureFault.PermissionDenied
        permission==PermissionObservation.Restricted -> CaptureFault.PermissionRestricted
        permission==PermissionObservation.NotDetermined -> CaptureFault.PermissionUndetermined
        else -> CaptureFault.PermissionUnknown
    }
}
internal interface MacHostAccess {
    /** The host must latch any revocation/focus loss as terminal until the
     * next explicit request; a transient StateFlow update can be conflated. */
    val snapshot:StateFlow<MacAccess>
    /** Called only inside the explicit user action. Must not return an unowned grant. */
    suspend fun requestForUserAction():MacAccess
}
internal interface MacCalls:DesktopCalls {
    fun prepare(format:IntArray):Long
    override fun create(rate:Int,channels:Int,capacity:Int):Long = -DesktopResult.UNSUPPORTED.toLong()
    override fun pushFake(token:Long,firstFrame:Long,interleaved:FloatArray,frames:Int):Int = DesktopResult.UNSUPPORTED
}
internal expect fun macHarnessCalls():MacCalls

/** Physical release must be attempted even when abort signals throw.
 * Retain abort as first cleanup failure and close as suppressed, without
 * replacing caller cancellation/start failure or repeating native release. */
private suspend fun settleRelease(abort:()->Unit,close:suspend ()->Unit):Result<Unit> {
    var first:Throwable?=null
    try { abort() } catch(failure:Throwable){first=failure}
    try { close() } catch(failure:Throwable){
        if(first==null)first=failure
        else if(first!==failure && first.suppressedExceptions.none{it===failure})first.addSuppressed(failure)
    }
    return first?.let{Result.failure(it)}?:Result.success(Unit)
}

/** Real native open and start may block/prompt, so both happen in caller
 * authorization preparation (never NonCancellable). Cancellation during
 * synchronous OS calls cannot interrupt the driver; local token ownership
 * survives dispatcher return and always closes late acquired resources. */
@OptIn(ExperimentalAtomicApi::class)
internal class MacCaptureBackend(
    private val host:MacHostAccess,
    private val native:MacCalls=macHarnessCalls(),
):CaptureBackend {
    override val capabilities=CaptureCapabilities(CaptureSupport.Available,AuthorizationPath.PrepareStream)
    override suspend fun inspect()=AccessSnapshot(host.snapshot.value.permission)
    override suspend fun prepare(request:MicrophoneRequest):Preparation {
        val initial=host.requestForUserAction()
        initial.fault()?.let { return Preparation.Rejected(it,AccessSnapshot(initial.permission)) }
        val parent=currentCoroutineContext()
        val scope=CoroutineScope(parent+Dispatchers.Default)
        val token=AtomicLong(0)
        var transferred=false
        var primary:Throwable?=null
        val format=IntArray(2)
        try {
            withContext(Dispatchers.Default) {
                currentCoroutineContext().ensureActive()
                host.snapshot.value.fault()?.let { throw CaptureException(it) }
                check(native.version()==1)
                val acquired=native.prepare(format)
                if(acquired<=0)throw CaptureException(DesktopResult.fault((-acquired).toInt())?:CaptureFault.BackendFailure)
                token.store(acquired)
                currentCoroutineContext().ensureActive()
                host.snapshot.value.fault()?.let{throw CaptureException(it)}
                val result=native.start(acquired)
                if(result!=DesktopResult.OK)throw CaptureException(DesktopResult.fault(result)?:CaptureFault.BackendFailure)
                currentCoroutineContext().ensureActive()
                host.snapshot.value.fault()?.let{throw CaptureException(it)}
            }
            currentCoroutineContext().ensureActive()
            val input=DesktopRingInput.adoptStarted(NativeAudioFormat(format[0],format[1]),native,token.load())
            val permit=MacPrepared(host,scope,input)
            transferred=true
            return Preparation.Prepared(permit)
        }catch(failure:Throwable){
            primary=failure
            throw failure
        }finally{
            if(!transferred){
                val acquired=token.exchange(0)
                if(acquired!=0L)withContext(NonCancellable+Dispatchers.Default){
                    val cleanup=settleRelease(
                        abort={native.abort(acquired,DesktopResult.ABORTED);Unit},
                        close={
                            val r=native.close(acquired,IntArray(1))
                            if(r!=DesktopResult.OK)throw CaptureException(DesktopResult.fault(r)?:CaptureFault.BackendFailure)
                        }
                    ).exceptionOrNull()
                    cleanup?.let{if(primary==null)throw it else if(primary!==it)primary!!.addSuppressed(it)}
                }
            }
        }
    }
}
@OptIn(ExperimentalAtomicApi::class)
private class MacPrepared(
    private val host:MacHostAccess,
    private val scope:CoroutineScope,
    private val input:DesktopRingInput,
):PreparedCapture {
    private enum class Phase { Prepared, Transferred, Settled }
    private val phase=AtomicReference(Phase.Prepared)
    private val release=CompletableDeferred<Result<Unit>>()
    private val since=TimeSource.Monotonic.markNow()
    private val watcher=scope.launch {
        while(isActive){
            val fault=host.snapshot.value.fault()
            if(fault!=null){
                val reason=if(fault==CaptureFault.HostInactive) DesktopResult.HOST_INACTIVE else DesktopResult.PERMISSION_REVOKED
                if(phase.compareAndSet(Phase.Prepared,Phase.Settled)){
                    settleUnclaimed(reason)
                }else if(phase.load()==Phase.Transferred)input.signalFault(reason)
                break
            }
            // Bounded live preparation ownership; no unattended recording
            // while a caller stores or delays claiming the scoped permit.
            if(since.elapsedNow()>=1.seconds && phase.compareAndSet(Phase.Prepared,Phase.Settled)){
                settleUnclaimed(DesktopResult.ABORTED);break
            }
            delay(10)
        }
    }
    private suspend fun settleUnclaimed(reason:Int) = withContext(NonCancellable+Dispatchers.Default){
        release.complete(settleRelease(
            abort={input.signalFault(reason);Unit},
            close={input.closeInput(false)}
        ))
        Unit
    }
    override suspend fun start():CaptureBackendSession {
        host.snapshot.value.fault()?.let { throw CaptureException(it) }
        if(!phase.compareAndSet(Phase.Prepared,Phase.Transferred))throw CaptureException(CaptureFault.ScopeExpired)
        try {
            // Transfer only. No permission request or driver start here.
            val backend=BufferedCaptureSession(input,scope)
            return object:CaptureBackendSession {
                // Rendezvous boundary: bounded worker on Default, no UI blocking
                // by driver read/status/release and no extra PCM queue.
                override val chunks=backend.chunks.flowOn(Dispatchers.Default).buffer(0)
                override val faults=backend.faults
                override suspend fun stopProducer()=withContext(Dispatchers.Default){backend.stopProducer()}
                override suspend fun close()=withContext(NonCancellable+Dispatchers.Default){
                    watcher.cancelAndJoin()
                    backend.close()
                }
            }
        }catch(failure:Throwable){
            phase.store(Phase.Settled)
            watcher.cancelAndJoin()
            settleUnclaimed(DesktopResult.ABORTED)
            release.await().exceptionOrNull()?.let{if(it!==failure)failure.addSuppressed(it)}
            throw failure
        }
    }
    override suspend fun abandon(){
        if(phase.compareAndSet(Phase.Prepared,Phase.Settled)){
            settleUnclaimed(DesktopResult.ABORTED)
        }
        if(phase.load()==Phase.Settled){
            watcher.cancelAndJoin()
            release.await().getOrThrow()
        }
    }
}
