@file:OptIn(kotlin.js.ExperimentalWasmJsInterop::class)

import io.github.ictimon.tinyasr.*
import io.github.ictimon.tinyasr.packs.*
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
@JsFun("(en,zh,calls)=>{globalThis.workerSmoke={ok:true,value:{en,zh,calls}};}")
private external fun succeeded(en:String,zh:String,calls:Int)
@JsFun("(message)=>{globalThis.workerSmoke={ok:false,error:message};}")
private external fun failed(message:String)
@JsFun("""() => {
    const original=globalThis.fetch;
    const urls=[];
    globalThis.fetch=(url,opts)=>{const path=new URL(url,location.href).pathname;
        if(path.startsWith("/tinyasr-models/")) urls.push(path);
        return original(url,opts);
    };
    return {restore:()=>{globalThis.fetch=original;return urls.join(",");}};
}""")
private external fun trackResourceRequests():JsAny
@JsFun("(guard)=>guard.restore()")
private external fun restoreResourceRequests(guard:JsAny):String

fun main() {
    MainScope().launch {
        try { runSmoke() }
        catch (failure: Throwable) { failed(failure.toString()) }
    }
}
private suspend fun runSmoke() = coroutineScope {
    val calls=mutableListOf<String>()
    val guard=trackResourceRequests()
    val staticSource=browserModelPackSource("/")
    val config=BrowserModelSetConfig("/kotlin-bridge.mjs","/worker.mjs",
        BrowserBytes.fromBlob(fetchBlob("/wasm").await<JsAny>()),
        ModelSet.auto(LatinPack,MandarinPack),
        BrowserByteSource { asset->
            calls.add(asset.name)
            staticSource.load(asset)
        },cacheNamespace="web-model-packs",cachePolicy=BrowserCachePolicy.Required)
    val latin=LatinPack.assets.single()
    val mandarin=MandarinPack.assets.single()
    val vad=CommonPack.assets.single { it.role==ModelRole.VAD }
    val lid=CommonPack.assets.single { it.role==ModelRole.LID }
    // An already-cancelled direct public source caller must not initiate fetch.
    val cancelledBeforeLoad=launch(start=CoroutineStart.UNDISPATCHED) {
        currentCoroutineContext().cancel()
        staticSource.load(vad)
        error("cancelled direct source returned")
    }
    cancelledBeforeLoad.join()
    check(cancelledBeforeLoad.isCancelled)
    // The exact final four URL assertion below includes any attempted request.

    check(runCatching {browserModelPackSource("https://invalid.example/")}.exceptionOrNull() is AsrException.InvalidInput)
    suspend fun load(url:String,sha:String):FloatArray {
        val pcm=fetchPcm(url,sha).await<JsAny>()
        return FloatArray(pcmSize(pcm)){pcmSample(pcm,it)}
    }
    val en=load("/pcm","06cc04ae48489b7b21000a2c3bfb6f21d687757791824dd16a5288998aaeed3f")
    val zh=load("/zh-pcm","0a61d6c89eefb984c3bbccde0fb95497e5a1b3508f3f2c70da9996a5faf5d695")
    val enCode=LanguageCode("en")
    val zhCode=LanguageCode("zh-Hans")
    var enText=""
    var zhText=""
    withTinyAsr(config){asr->
        check(asr.capabilities.supportsLanguageDetection)
        check(calls.toSet()==setOf(lid.name,vad.name)&&calls.size==2)
        val detected=asr.detectLanguage(PcmSource.fromSamples(en))
        check(detected is LanguageDetection.Detected && detected.language==enCode)
        var starts=0
        val input=PcmSource.singleUse(flow {
            starts++
            emit(PcmChunk.copyOf(0,en.copyOfRange(0,60000)))
            emit(PcmChunk.copyOf(60000,en.copyOfRange(60000,120000)))
            emit(PcmChunk.copyOf(120000,en.copyOfRange(120000,en.size)))
        })
        val auto=asr.transcribe(input,Language.auto())
        check(starts==1 && auto.language==enCode && auto.completion==Completion.SPEECH && auto.units.size==17)
        check(calls.toSet()==setOf(lid.name,vad.name,latin.name) && calls.size==3)
        val exact=asr.transcribe(PcmSource.fromSamples(en),Language.English)
        check(exact.units==auto.units)
        enText=auto.text
        val autoLive=asr.recognize(PcmSource.fromSamples(zh)).toList().last()
        check(autoLive.language==zhCode && autoLive.completion==Completion.SPEECH)
        val exactLive=asr.recognize(PcmSource.fromSamples(zh),Language.Exact(zhCode)).toList().last()
        check(exactLive.confirmed==autoLive.confirmed)
        zhText=autoLive.text
        check(calls.size==4&&calls.toSet()==setOf(lid.name,vad.name,latin.name,mandarin.name))
        var unclaimed=0
        val unsupported=PcmSource.singleUse(flow { unclaimed++; emit(PcmChunk.copyOf(0,en.copyOf(1600))) })
        val unknown=Language.auto(LanguageDetectionOptions(listOf(LanguageCode("yue"))))
        check(runCatching { asr.transcribe(unsupported,unknown) }.exceptionOrNull() is AsrException.LanguageUncertain)
        check(unclaimed==0)
        val fallback=asr.transcribe(PcmSource.fromSamples(en),
            Language.auto(LanguageDetectionOptions(listOf(LanguageCode("yue"))),fallback=enCode))
        check(fallback.units==exact.units && fallback.languageDetection is LanguageDetection.Uncertain)
        val high=asr.detectLanguage(PcmSource.fromSamples(en),LanguageDetectionOptions(minimumConfidence=1f))
        check(high is LanguageDetection.Uncertain || high is LanguageDetection.Detected && high.confidence==1f)
        val silence=asr.transcribe(PcmSource.fromSamples(FloatArray(1600)),Language.auto())
        check(silence.completion==Completion.NO_SPEECH)
        check(calls.size==4)
    }
    val fetched=restoreResourceRequests(guard).split(",")
    check(fetched.size==4 && fetched.toSet()==setOf(
        "/tinyasr-models/common/${vad.name}.pack",
        "/tinyasr-models/common/${lid.name}.pack",
        "/tinyasr-models/latin/${latin.name}.pack",
        "/tinyasr-models/mandarin/${mandarin.name}.pack"))
    succeeded(enText,zhText,calls.size)
}
