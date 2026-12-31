@file:OptIn(kotlin.js.ExperimentalWasmJsInterop::class)
package io.github.ictimon.tinyasr.audio

import kotlinx.coroutines.*
import kotlin.js.JsAny
import kotlin.js.Promise
import kotlin.time.TimeSource
import kotlin.time.Duration.Companion.seconds

internal actual class ForegroundAdmissionGate actual constructor() {
    // All browser host state and port handlers run on the one JS dispatcher.
    actual fun <T> locked(block:()->T):T=block()
}

/** One explicit foreground browser attempt; no SDK permission API. */
class BrowserMicrophoneAccess {
    private val gate=ForegroundAccessController()
    fun foreground(active:Boolean)=gate.foreground(active)
    fun beginPermissionCheck()=gate.beginPermissionCheck()
    fun permissionResult(observed:PermissionObservation)=gate.permissionResult(observed)
    fun explicitStart()=gate.explicitStart()
    fun cancel()=gate.cancel()
    fun revoke()=gate.revoke()
    fun privacyMuted()=gate.muted()
    fun deviceLost()=gate.deviceLost()
    fun interrupted()=gate.interrupted()
    internal val host get()=gate.host
    internal fun admit(job:Job)=gate.admit(job)
    internal fun fault()=host.captureFault()
}

@JsFun("""(url)=>{try {
    if(!url || /[\s\\\x00-\x1f\x7f]/.test(url) || /%(?![0-9a-fA-F]{2})/.test(url)) return null;
    const u=new URL(url,location.href);
    return u.origin===location.origin && ["http:","https:"].includes(u.protocol) &&
      !u.username && !u.password ? u.href : null;
}catch{return null;}}""")
private external fun sameOriginUrl(url:String):String?
@JsFun("(url)=>import(url)")
private external fun importModule(url:String):Promise<JsAny>
@JsFun("(m)=>typeof m.probe==='function' && typeof m.begin==='function'")
private external fun validModule(m:JsAny):Boolean
@JsFun("()=>globalThis.isSecureContext===true && typeof globalThis.AudioContext==='function' && typeof globalThis.AudioWorkletNode==='function'")
private external fun supported():Boolean
@JsFun("()=>document.hidden===true")
private external fun hidden():Boolean
@JsFun("(m,p)=>m.probe(p)")
private external fun probe(m:JsAny,p:Promise<JsAny>):JsAny
@JsFun("(p)=>p.observation()")
private external fun probeResult(p:JsAny):String?
@JsFun("(m,p,url,admit,block,fault)=>m.begin(p,url,admit,block,fault)")
private external fun begin(m:JsAny,p:Promise<JsAny>,url:String,admit:()->Boolean,
    block:(Int,Double,Int,JsAny)->Boolean,fault:(String)->Unit):JsAny
@JsFun("(c)=>c.phase()")
private external fun phase(c:JsAny):String
@JsFun("(c)=>c.fault()")
private external fun faultName(c:JsAny):String?
@JsFun("(c)=>c.rate()")
private external fun rate(c:JsAny):Int
@JsFun("(c)=>c.stop()")
private external fun stop(c:JsAny):Boolean
@JsFun("(c)=>c.close()")
private external fun close(c:JsAny):Promise<JsAny>
@JsFun("(a,i)=>a[i]")
private external fun sample(a:JsAny,i:Int):Float
@JsFun("(v)=>v===true")
private external fun success(v:JsAny):Boolean

/** Load explicit same-origin sidecar BEFORE the user gesture; inert. */
class BrowserMicrophoneRuntime internal constructor(internal val module:JsAny,internal val workletUrl:String)
suspend fun loadBrowserMicrophoneRuntime(moduleUrl:String,workletUrl:String):BrowserMicrophoneRuntime {
    currentCoroutineContext().ensureActive()
    val normalizedModule=sameOriginUrl(moduleUrl)?:throw CaptureException(CaptureFault.Unsupported)
    val normalizedWorklet=sameOriginUrl(workletUrl)?:throw CaptureException(CaptureFault.Unsupported)
    val module=try{importModule(normalizedModule).await<JsAny>()}
    catch(e:CancellationException){throw e}
    catch(e:Throwable){throw CaptureException(CaptureFault.Unsupported)}
    currentCoroutineContext().ensureActive()
    if(!validModule(module))throw CaptureException(CaptureFault.Unsupported)
    return BrowserMicrophoneRuntime(module,normalizedWorklet)
}

/**
 * Host calls from explicit permission-check gesture. acquire synchronously
 * initiates host getUserMedia; the returned stream is exclusively transferred
 * to the probe, stopped on arrival even after cancellation. Grant never arms
 * recording: use a separate explicitStart action.
 */
suspend fun BrowserMicrophoneRuntime.probePermission(access:BrowserMicrophoneAccess,
    acquire:()->Promise<JsAny>):PermissionObservation {
    currentCoroutineContext().ensureActive()
    if(!supported())throw CaptureException(CaptureFault.Unsupported)
    if(hidden())throw CaptureException(CaptureFault.HostInactive)
    if(!access.beginPermissionCheck())throw CaptureException(CaptureFault.ScopeExpired)
    try {
        val pending=probe(module,acquire())
        while(true){
            currentCoroutineContext().ensureActive()
            access.host.snapshot.value.terminal?.let {
                if(it==CaptureFault.Cancelled)throw CancellationException("explicit host cancel")
                throw CaptureException(it)
            }
            probeResult(pending)?.let{
                val observation=PermissionObservation.valueOf(it)
                access.permissionResult(observation)
                return observation
            }
            delay(5)
        }
    } catch(e:CancellationException){access.cancel();throw e}
    catch(e:CaptureException){throw e}
    catch(e:Throwable){access.permissionResult(PermissionObservation.Unknown);throw CaptureException(CaptureFault.PermissionUnknown)}
}

/** Host-supplied acquire initiates getUserMedia only when explicit Start is
 * consumed. Transfer exclusively owned stream/tracks; never a shared stream.
 * SDK never queries/request permissions or automatically retries. */
fun createBrowserMicrophoneHost(access:BrowserMicrophoneAccess,runtime:BrowserMicrophoneRuntime,
    acquire:()->Promise<JsAny>):MicrophoneHost =
    MicrophoneHost(BrowserCaptureBackend(access,runtime,acquire))

private class BrowserInput(private val access:BrowserMicrophoneAccess):MonoCaptureInput {
    private var ring:NativeAudioRing?=null
    private var controller:JsAny?=null
    private var sticky:CaptureFault?=null
    private var aborted=false
    private val block=FloatArray(2048)
    override val format get()=checkNotNull(ring).format
    private fun reason(name:String)=CaptureFault.entries.firstOrNull{it.name==name}?:CaptureFault.BackendFailure
    fun noteFault(name:String){if(sticky==null)sticky=access.fault()?:ring?.fault?:reason(name)}
    override val fault:CaptureFault? get(){
        if(sticky==null)sticky=access.fault()?:ring?.fault?:controller?.let{faultName(it)?.let(::reason)}
        return sticky
    }
    override val isAborted get()=aborted||ring?.isAborted==true
    fun setController(c:JsAny){check(controller==null);controller=c}
    private fun fail(reason:CaptureFault):Boolean { if(sticky==null)sticky=reason;abort();return false }
    private fun makeRing(rate:Int):NativeAudioRing {
        if(rate !in listOf(16000,44100,48000))throw CaptureException(CaptureFault.Unsupported)
        return NativeAudioRing(NativeAudioFormat(rate,1),32768).also{ring=it}
    }
    fun ready(rate:Int){if(ring==null)makeRing(rate)}
    fun offer(rate:Int,first:Double,frames:Int,pcm:JsAny):Boolean {
        if(fault!=null||aborted)return false
        if(frames !in 1..block.size || !first.isFinite() || first<0 || first>9007199254740991.0 || first.toLong().toDouble()!=first)
            return fail(CaptureFault.InvalidPcm)
        val target=ring?:makeRing(rate)
        if(target.format.rate!=rate)return fail(CaptureFault.DeviceLost)
        for(i in 0 until frames)block[i]=sample(pcm,i)
        val result=target.offer(first.toLong(),block,0,frames)
        if(result!=OfferResult.Accepted)return fail(target.fault?:CaptureFault.ClosedBeforeEof)
        return true
    }
    override fun readInto(destination:FloatArray)=if(fault==null)ring?.readInto(destination)?:0 else 0
    override fun drained()=ring?.drained()==true
    override fun seal(){ring?.seal()}
    override fun abort(){aborted=true;ring?.abort()}
    suspend fun stopAndSeal() {
        val c=checkNotNull(controller)
        if(!stop(c))throw CaptureException(fault?:CaptureFault.BackendFailure)
        val start=TimeSource.Monotonic.markNow()
        while(phase(c)!="drained"){
            currentCoroutineContext().ensureActive()
            fault?.let{throw CaptureException(it)}
            if(start.elapsedNow()>=5.seconds){fail(CaptureFault.BackendFailure);throw CaptureException(CaptureFault.BackendFailure)}
            delay(5)
        }
        fault?.let{throw CaptureException(it)}
        seal()
    }
    override suspend fun closeInput(normalDrain:Boolean){
        if(!normalDrain)abort()
        controller?.let { if(!success(close(it).await<JsAny>()))throw CaptureException(CaptureFault.BackendFailure) }
    }
}

private class BrowserCaptureBackend(private val access:BrowserMicrophoneAccess,
    private val runtime:BrowserMicrophoneRuntime,private val acquire:()->Promise<JsAny>):CaptureBackend {
    override val capabilities get()=CaptureCapabilities(if(supported())CaptureSupport.Available else CaptureSupport.Unsupported,AuthorizationPath.PrepareStream)
    override suspend fun inspect()=AccessSnapshot(access.host.snapshot.value.permission)
    override suspend fun prepare(request:MicrophoneRequest):Preparation {
        val initial=access.host.requestForUserAction()
        initial.fault()?.let{return Preparation.Rejected(it,AccessSnapshot(initial.permission))}
        val scope=CoroutineScope(currentCoroutineContext());val job=scope.coroutineContext.job
        val input=BrowserInput(access)
        try {
            access.admit(job)
            if(!supported())throw CaptureException(CaptureFault.Unsupported)
            if(hidden())throw CaptureException(CaptureFault.HostInactive)
            // Invoke host callback synchronously under its explicit action;
            // JS sidecar immediately owns late settlement of the promise.
            val c=begin(runtime.module,acquire(),runtime.workletUrl,
                {job.isActive&&access.fault()==null&&!input.isAborted},input::offer,input::noteFault)
            input.setController(c)
            while(phase(c)!="running"){
                access.admit(job)
                input.fault?.let{throw CaptureException(it)}
                delay(5)
            }
            access.admit(job)
            input.fault?.let{throw CaptureException(it)}
            input.ready(rate(c))
            return Preparation.Prepared(BrowserPrepared(access,scope,input))
        }catch(e:Throwable){
            withContext(NonCancellable){runCatching{input.closeInput(false)}.exceptionOrNull()?.let{if(it!==e)e.addSuppressed(it)}}
            throw e
        }
    }
}

private class BrowserPrepared(private val access:BrowserMicrophoneAccess,private val scope:CoroutineScope,
    private val input:BrowserInput):PreparedCapture {
    private var claimed=false
    private var expired=false
    private val mark=TimeSource.Monotonic.markNow()
    private val watcher=scope.launch {
        while(!claimed&&!expired&&mark.elapsedNow()<1.seconds&&input.fault==null)delay(5)
        if(!claimed){expired=true;withContext(NonCancellable){runCatching{input.closeInput(false)}}}
    }
    override suspend fun start():CaptureBackendSession {
        access.admit(scope.coroutineContext.job)
        if(claimed||expired||mark.elapsedNow()>=1.seconds)throw CaptureException(input.fault?:CaptureFault.ScopeExpired)
        claimed=true;watcher.cancel()
        input.fault?.let{throw CaptureException(it)}
        val backend=BufferedCaptureSession(input,scope,postReleaseFault={access.fault()})
        return object:CaptureBackendSession{
            override val chunks=backend.chunks
            override val faults=backend.faults
            override fun terminalFault()=backend.faults.value?:input.fault?.let(backend::noteExternalFault)
            override suspend fun stopProducer()=input.stopAndSeal()
            override suspend fun close()=backend.close()
        }
    }
    override suspend fun abandon(){
        expired=true;watcher.cancelAndJoin();input.closeInput(false)
    }
}
