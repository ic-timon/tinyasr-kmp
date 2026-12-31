@file:OptIn(kotlin.js.ExperimentalWasmJsInterop::class)

import io.github.ictimon.tinyasr.*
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
@JsFun("(file,live,text,calls,unsupported,cancelled)=>{globalThis.workerSmoke={ok:true,value:{file,live,text,calls,unsupported,cancelled}};}")
private external fun succeeded(file: Int, live: Int, text: String, calls: Int, unsupported: Boolean, cancelled: Boolean)
@JsFun("(message)=>{globalThis.workerSmoke={ok:false,error:message};}")
private external fun failed(message: String)
@JsFun("() => {const prior=WebAssembly.validate; WebAssembly.validate=()=>false; return ()=>{WebAssembly.validate=prior;};}")
private external fun denySimdForTest(): JsAny
@JsFun("(restore)=>restore()")
private external fun restoreSimdForTest(restore: JsAny)
@JsFun("() => globalThis.typedCancelProbe?.release != null")
private external fun cacheProbeReady(): Boolean
@JsFun("() => globalThis.typedCancelProbe.release()")
private external fun releaseCacheProbe()
@JsFun("() => globalThis.typedCancelProbe.calls.join(',')")
private external fun cacheProbeCalls(): String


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
    val restore=denySimdForTest()
    try {check(runCatching {openTinyAsr(config)}.exceptionOrNull() is AsrException.Unsupported && sourceCalls==0)}
    finally {restoreSimdForTest(restore)}
    val cancelledOpen=launch {
        openTinyAsr(config.copy(moduleUrl="/cancel-host.mjs")).close()
        error("cancelled opening returned")
    }
    withTimeout(10_000) { while(!cacheProbeReady()) yield() }
    cancelledOpen.cancel()
    releaseCacheProbe()
    withTimeout(10_000) { cancelledOpen.join() }
    check(cancelledOpen.isCancelled && sourceCalls==0)
    check(cacheProbeCalls()=="init,asset,close")
    var fileCount=0
    var liveCount=0
    var transcript=""
    var unsupported=false
    var cancelled=false
    var owner: TinyAsr?=null
    withTinyAsr(config) { asr ->
        owner=asr
        check(asr.capabilities.upstreamApiVersion==10 && Language.English.code in asr.capabilities.availableLanguages)
        check(!asr.capabilities.supportsLanguageDetection)
        var starts=0
        val single=PcmSource.singleUse(flow {
            starts++
            var offset=0
            while(offset<pcm.size){
                val end=minOf(offset+60000,pcm.size)
                emit(PcmChunk.copyOf(offset.toLong(),pcm.copyOfRange(offset,end)))
                offset=end
            }
        })
        check(runCatching { asr.transcribe(single,Language.auto()) }.exceptionOrNull() is AsrException.Unsupported)
        check(runCatching { asr.recognize(single,Language.English,StreamingOptions(context=RecognitionContext(title="x\u0000"))).toList() }.exceptionOrNull() is AsrException.InvalidInput)
        check(starts==0)
        val file=asr.transcribe(single,Language.English)
        check(file.completion==Completion.SPEECH && file.units.size==17 && starts==1)
        check(runCatching{asr.transcribe(single,Language.English)}.exceptionOrNull() is AsrException.InputConsumed)
        val live=asr.recognize(PcmSource.fromSamples(pcm),Language.English).toList()
        check(live.last().completion==Completion.SPEECH && live.last().confirmed.size==17)
        check(live.last().text==file.text)
        check(live.zipWithNext().all { (a,b)->a.revision<b.revision })
        val ready=CompletableDeferred<Unit>()
        var terminal=false
        val pending=launch {
            asr.recognize(PcmSource.singleUse(flow {
                emit(PcmChunk.copyOf(0,pcm.copyOf(1600)))
                ready.complete(Unit)
                awaitCancellation()
            }),Language.English).collect { if(it.completion!=null)terminal=true }
        }
        withTimeout(10_000){ready.await()}
        pending.cancelAndJoin()
        check(!terminal)
        val reuse=asr.transcribe(PcmSource.fromSamples(FloatArray(1600)),Language.English)
        check(reuse.completion==Completion.NO_SPEECH)
        fileCount=file.units.size;liveCount=live.last().confirmed.size;transcript=file.text
        unsupported=true;cancelled=true
    }
    check(runCatching { owner!!.transcribe(PcmSource.fromSamples(pcm),Language.English) }.exceptionOrNull() is AsrException.Closed)
    check(sourceCalls==2)
    succeeded(fileCount,liveCount,transcript,sourceCalls,unsupported,cancelled)
}
