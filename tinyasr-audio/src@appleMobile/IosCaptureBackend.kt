@file:OptIn(kotlin.concurrent.atomics.ExperimentalAtomicApi::class, kotlinx.coroutines.ExperimentalCoroutinesApi::class)
package io.github.ictimon.tinyasr.audio

import kotlinx.coroutines.*
import kotlinx.coroutines.flow.buffer
import kotlinx.coroutines.flow.flowOn
import kotlin.concurrent.atomics.AtomicReference
import kotlin.time.TimeSource
import kotlin.time.TimeMark
import kotlin.time.Duration.Companion.seconds

/** Private driver seam. Construction/start are potentially prompting
 * operations and belong only to explicit prepare. Worker owns disposal. */
internal interface IosTapDriver {
    val format:NativeAudioFormat
    fun start(ingress:IosTapIngress,admit:()->Unit)
    fun stop()
    fun close()
}

internal class IosTapInput(
    private val access:IosMicrophoneAccess,scope:CoroutineScope,private val open:(()->Unit)->IosTapDriver,
):MonoCaptureInput {
    private val ingress=AtomicReference<IosTapIngress?>(null)
    private val mode=AtomicReference(IosTapMode.Running)
    private val sticky=AtomicReference<CaptureFault?>(null)
    private val ready=CompletableDeferred<Result<Unit>>()
    private val settled=CompletableDeferred<Result<Unit>>()
    override val format get()=checkNotNull(ingress.load()).format
    override val fault get()=sticky.load() ?: ingress.load()?.fault ?: access.fault()
    override val isAborted get()=mode.load()==IosTapMode.Abort || ingress.load()?.ring?.isAborted==true
    override fun readInto(destination:FloatArray):Int = if(fault==null)ingress.load()?.ring?.readInto(destination)?:0 else 0
    override fun drained()=ingress.load()?.ring?.drained()==true
    override fun seal(){mode.compareAndSet(IosTapMode.Running,IosTapMode.Stop);ingress.load()?.stop()}
    override fun abort(){mode.store(IosTapMode.Abort);ingress.load()?.abort()}
    suspend fun awaitReady()=ready.await().getOrThrow()
    suspend fun stopAndSeal(){seal();settled.await().getOrThrow();fault?.let{throw CaptureException(it)}}
    override suspend fun closeInput(normalDrain:Boolean){if(!normalDrain)abort();settled.await().getOrThrow()}
    init {scope.launch(Dispatchers.Default,start=CoroutineStart.ATOMIC){runDriver()}}

    private suspend fun runDriver(){
        var driver:IosTapDriver?=null
        var attemptedStart=false
        var primary:Throwable?=null
        var cleanup:Throwable?=null
        val job=currentCoroutineContext().job
        fun admit(){
            access.admit(job)
            if(mode.load()!=IosTapMode.Running)throw CancellationException("capture admission ended")
        }
        fun fail(reason:CaptureFault){sticky.compareAndSet(null,ingress.load()?.fault?:reason);abort()}
        fun reason(e:Throwable)=when(e){is CaptureException->e.fault;is CancellationException->CaptureFault.Cancelled;else->CaptureFault.BackendFailure}
        try{
            admit()
            val owned=open(::admit);driver=owned
            val tap=IosTapIngress(owned.format);ingress.store(tap)
            admit()
            attemptedStart=true
            owned.start(tap,::admit)
            admit()
            tap.fault?.let{throw CaptureException(it)}
            ready.complete(Result.success(Unit))
            while(mode.load()==IosTapMode.Running){
                job.ensureActive()
                access.admit(job)
                tap.fault?.let{throw CaptureException(it)}
                delay(5)
            }
        }catch(e:Throwable){
            primary=if(e is CaptureException || e is CancellationException)e else CaptureException(reason(e)).also{it.addSuppressed(e)}
            fail(reason(e))
        }finally{
            withContext(NonCancellable){
                fun settle(block:()->Unit){try{block()}catch(e:Throwable){if(cleanup==null)cleanup=e else if(cleanup!==e)cleanup!!.addSuppressed(e)}}
                val tap=ingress.load()
                // Stop callback admission before stopping/removing the owned
                // tap. Already-admitted bounded copy may finish before seal.
                if(mode.load()==IosTapMode.Stop)tap?.stop() else tap?.abort()
                driver?.let{if(attemptedStart)settle{it.stop()};settle{it.close()}}
                val mark=TimeSource.Monotonic.markNow()
                while(tap?.callbackActive==true && mark.elapsedNow()<1.seconds)delay(1)
                if(tap?.callbackActive==true){settle{throw CaptureException(CaptureFault.BackendFailure)}}
                cleanup?.let{if(primary==null)fail(reason(it));if(primary!==it)primary?.addSuppressed(it)}
                access.fault()?.let(::fail)
                if(!job.isActive)fail(CaptureFault.Cancelled)
                if(mode.load()==IosTapMode.Stop && fault==null && cleanup==null)tap?.ring?.seal() else abort()
                if(!ready.isCompleted)ready.complete(Result.failure(primary?:cleanup?:CaptureException(fault?:CaptureFault.ClosedBeforeEof)))
                settled.complete(cleanup?.let{Result.failure(it)}?:Result.success(Unit))
            }
        }
    }
}

internal class IosCaptureBackend(
    private val access:IosMicrophoneAccess,private val open:(()->Unit)->IosTapDriver,
    private val clock:TimeSource=TimeSource.Monotonic,
):CaptureBackend {
    override val capabilities=CaptureCapabilities(CaptureSupport.Available,AuthorizationPath.PrepareStream)
    override suspend fun inspect()=AccessSnapshot(access.host.snapshot.value.permission)
    override suspend fun prepare(request:MicrophoneRequest):Preparation {
        val initial=access.host.requestForUserAction()
        initial.fault()?.let{return Preparation.Rejected(it,AccessSnapshot(initial.permission))}
        access.fault()?.let{return Preparation.Rejected(it,AccessSnapshot(initial.permission))}
        val scope=CoroutineScope(currentCoroutineContext())
        val input=IosTapInput(access,scope,open)
        try {
            input.awaitReady();currentCoroutineContext().ensureActive()
            input.fault?.let{throw CaptureException(it)}
            return Preparation.Prepared(IosPrepared(access,scope,input,clock.markNow()))
        }catch(e:Throwable){
            withContext(NonCancellable){runCatching{input.closeInput(false)}.exceptionOrNull()?.let{if(it!==e)e.addSuppressed(it)}}
            throw e
        }
    }
}

private class IosPrepared(
    private val access:IosMicrophoneAccess,private val scope:CoroutineScope,
    private val input:IosTapInput,private val since:TimeMark,
):PreparedCapture{
    private enum class Phase{Prepared,Claiming,Transferred,Settled}
    private val phase=AtomicReference(Phase.Prepared)
    private val watcher=scope.launch{
        delay(1000)
        if(phase.compareAndSet(Phase.Prepared,Phase.Settled))withContext(NonCancellable){runCatching{input.closeInput(false)}}
    }
    override suspend fun start():CaptureBackendSession{
        if(!phase.compareAndSet(Phase.Prepared,Phase.Claiming)){
            scope.coroutineContext.ensureActive();throw CaptureException(input.fault?:CaptureFault.ScopeExpired)
        }
        try{
            access.admit(scope.coroutineContext.job)
            if(since.elapsedNow()>=1.seconds)throw CaptureException(CaptureFault.ScopeExpired)
            input.fault?.let{throw CaptureException(it)}
            val backend=BufferedCaptureSession(input,scope,postReleaseFault={access.fault()})
            check(phase.compareAndSet(Phase.Claiming,Phase.Transferred));watcher.cancel()
            return object:CaptureBackendSession{
                override val chunks=backend.chunks.flowOn(Dispatchers.Default).buffer(0)
                override val faults=backend.faults
                override fun terminalFault()=backend.faults.value?:input.fault?.let(backend::noteExternalFault)
                override suspend fun stopProducer()=input.stopAndSeal()
                override suspend fun close()=backend.close()
            }
        }catch(e:Throwable){
            phase.store(Phase.Settled);watcher.cancel()
            withContext(NonCancellable){runCatching{input.closeInput(false)}.exceptionOrNull()?.let{if(it!==e)e.addSuppressed(it)}}
            throw e
        }
    }
    override suspend fun abandon(){
        if(phase.compareAndSet(Phase.Prepared,Phase.Settled)||phase.load()==Phase.Settled){
            watcher.cancelAndJoin();input.closeInput(false)
        }
    }
}
