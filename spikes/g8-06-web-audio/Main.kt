@file:OptIn(kotlin.js.ExperimentalWasmJsInterop::class)

import io.github.ictimon.tinyasr.*
import io.github.ictimon.tinyasr.audio.*
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.*
import kotlin.js.JsAny
import kotlin.js.Promise

// Host-controlled explicit local test resources only; no SDK auto-fetch.
@JsFun("(url) => fetch(url).then(r=>{if(!r.ok)throw Error('fixture unavailable');return r.blob();})")
private external fun fetchBlob(url: String): Promise<JsAny>
@JsFun("""(url,pin) => fetch(url).then(r=>r.arrayBuffer()).then(async bytes=>{
    const hash=Array.from(new Uint8Array(await crypto.subtle.digest("SHA-256",bytes)),b=>b.toString(16).padStart(2,"0")).join("");
    if(hash!==pin)throw Error("PCM pin differs"); return new Float32Array(bytes);
})""")
private external fun fetchPcm(url: String, pin: String): Promise<JsAny>
@JsFun("(pcm)=>pcm.length")
private external fun pcmSize(pcm: JsAny): Int
@JsFun("(pcm,i)=>pcm[i]")
private external fun pcmSample(pcm: JsAny,i: Int): Float
@JsFun("(live,calls)=>{globalThis.workerSmoke={ok:true,value:{sameModeLiveUnits:live,modelSourceCalls:calls,invalidConfigNoAcquire:true,probeStopped:true,unarmedNoAcquire:true,lateTrackStopped:true,deliveredReleased:true,overrunAborted:true,fakeMediaOnly:true}};}")
private external fun succeeded(live:Int,calls:Int)
@JsFun("(message)=>{globalThis.workerSmoke={ok:false,error:message};}")
private external fun failed(message: String)

@JsFun("()=>location.host")
private external fun localAuthority():String
@JsFun("()=>globalThis.audioFake.acquire()")
private external fun acquire():Promise<JsAny>
@JsFun("()=>globalThis.audioFake.delay()")
private external fun delayed():Promise<JsAny>
@JsFun("()=>globalThis.audioFake.pending!==null")
private external fun pending():Boolean
@JsFun("()=>globalThis.audioFake.pending()")
private external fun resolveLate()
@JsFun("(name)=>globalThis.audioFake[name]")
private external fun count(name:String):Int
@JsFun("(p,s,n)=>globalThis.audioFake.feed(p,s,n)")
private external fun feed(p:JsAny,s:Int,n:Int):Boolean

private fun armed():BrowserMicrophoneAccess = BrowserMicrophoneAccess().apply {
    foreground(true);check(beginPermissionCheck());check(permissionResult(PermissionObservation.Granted))
    check(explicitStart())
}
fun main() {
    MainScope().launch {
        try { runSmoke() }
        catch (failure: Throwable) { failed(failure.toString()) }
    }
}
private suspend fun runSmoke() = coroutineScope {
    val asrAsset = PackAsset(ModelRole.ASR, "en-es-it-pt.tzf.gz", 36923569,
        "93d31b5893148bc52012611ad0075fd84d1b51eee5b32bac8fca39fa1c8afdf3",
        ModelEncoding(32201841,"7f2dcfcf16abd076769291aff538afa48ae08697c1ec69b90c7b9896f28b2e20"))
    val vadAsset = PackAsset(ModelRole.VAD, "silero_vad.onnx.gz", 2204103,
        "f6f4407b41e05e277e7f5cfd9b9ae957b1dfe763c6076a934734c0b448e09b31",
        ModelEncoding(1936861,"4f4fd094f7d05a852d037c5c190c91fd2c0b87047f4f788da63ad7322e7fbc13"))
    val modelPack = ModelPack("0b8ad96c026b90e3d47e20fa2b3d7b0c87a68239-en-vad",
        listOf("en","es","it","pt").map(::LanguageCode), listOf(asrAsset,vadAsset))
    val pcmJs = fetchPcm("/pcm","06cc04ae48489b7b21000a2c3bfb6f21d687757791824dd16a5288998aaeed3f").await<JsAny>()
    val pcm = FloatArray(pcmSize(pcmJs)) { pcmSample(pcmJs,it) }
    check(pcm.size == 120640)
    var sourceCalls = 0
    val config = BrowserTinyAsrConfig(
        moduleUrl="/kotlin-bridge.mjs",workerUrl="/worker.mjs",
        wasm=BrowserBytes.fromBlob(fetchBlob("/wasm").await<JsAny>()),pack=modelPack,
        source=BrowserByteSource { asset ->
            sourceCalls++
            val path=when(asset.role){ModelRole.ASR->"/asr-gzip";ModelRole.VAD->"/vad-gzip";else->error("unexpected asset")}
            BrowserBytes.fromBlob(fetchBlob(path).await<JsAny>())
        },
        cacheNamespace="typed-web-smoke",cachePolicy=BrowserCachePolicy.Required,
    )

    // Invalid URLs must reject inertly, before any host acquire or context.
    for((module,worklet) in listOf(
        "/capture.mjs" to "https://example.invalid/worklet.mjs",
        "https://example.invalid/module.mjs" to "/capture-worklet.mjs",
        "/capture.mjs" to "http://[",
        "/capture.mjs" to "/bad%url",
        "/capture.mjs" to "/capture worklet.mjs",
        "http://user:pass@"+localAuthority()+"/capture.mjs" to "/capture-worklet.mjs",
        "/capture.mjs" to "http://user:pass@"+localAuthority()+"/capture-worklet.mjs"
    )){
        val failure=runCatching {loadBrowserMicrophoneRuntime(module,worklet)}.exceptionOrNull()
        check(failure is CaptureException&&failure.fault==CaptureFault.Unsupported)
    }
    val missing=runCatching {loadBrowserMicrophoneRuntime("/cancel-host.mjs","/capture-worklet.mjs")}.exceptionOrNull()
    check(missing is CaptureException&&missing.fault==CaptureFault.Unsupported)
    check(count("acquired")==0&&count("created")==0)
    val runtime=loadBrowserMicrophoneRuntime("/capture.mjs","/capture-worklet.mjs")
    val gate=BrowserMicrophoneAccess();gate.foreground(true)
    check(runtime.probePermission(gate,::acquire)==PermissionObservation.Granted)
    check(count("stopped")==1&&count("created")==0)
    val host=createBrowserMicrophoneHost(gate,runtime,::acquire)
    host.withAuthorization { check(it is AuthorizationResult.Rejected) }
    check(count("acquired")==1)

    val waitingGate=armed()
    val waiting=createBrowserMicrophoneHost(waitingGate,runtime,::delayed)
    val task=launch {waiting.withMicrophone{error("late media admitted")}}
    withTimeout(2000){while(!pending())delay(5)}
    task.cancelAndJoin();resolveLate()
    withTimeout(2000){while(count("stopped")!=2)delay(5)}
    check(count("closed")==1)

    check(gate.explicitStart())
    var delivered=0
    withTinyAsr(config){asr->
        val reference=asr.recognize(PcmSource.fromSamples(pcm),Language.English).toList().last()
        host.withMicrophone{mic->
            val result=async {asr.recognize(mic,Language.English).toList().last()}
            var at=0
            while(at<pcm.size){
                val n=minOf(128,pcm.size-at)
                check(feed(pcmJs,at,n));at+=n;delay(4)
            }
            mic.stop()
            val actual=withTimeout(20000){result.await()}
            check(actual.completion==Completion.SPEECH&&actual.confirmed==reference.confirmed&&actual.text==reference.text)
            delivered=actual.confirmed.size
            check(mic.state.value.outcome==CaptureOutcome.Delivered(pcm.size.toLong()))
            check(mic.state.value.release==CaptureRelease.Released)
        }
    }
    check(delivered==17&&count("stopped")==3&&count("closed")==2&&sourceCalls==2)

    val overGate=armed()
    val over=createBrowserMicrophoneHost(overGate,runtime,::acquire)
    var overrun=false
    try {
        over.withMicrophone{mic->
            // Two full worklet blocks without a port ACK: the real processor
            // must report overrun instead of silently dropping audio.
            repeat(32){feed(pcmJs,it*128,128)}
            mic.chunks.collect()
        }
    }catch(e:CaptureException){overrun=e.fault==CaptureFault.Overrun}
    check(overrun&&count("stopped")==4&&count("closed")==3)
    succeeded(delivered,sourceCalls)
}
