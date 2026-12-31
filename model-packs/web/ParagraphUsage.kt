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
@JsFun("(units,calls)=>{globalThis.workerSmoke={ok:true,value:{units,calls}};}")
private external fun succeeded(units:Int,calls:Int)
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
private fun words(units:List<TimedText>)=units.filterNot{it.text=="\n"||it.text=="\n\n"}
private suspend fun runSmoke()=coroutineScope {
    val calls=mutableListOf<String>()
    val guard=trackResourceRequests()
    val source=browserModelPackSource("/")
    val config=BrowserModelSetConfig("/kotlin-bridge.mjs","/worker.mjs",
        BrowserBytes.fromBlob(fetchBlob("/wasm").await<JsAny>()),ModelSet.auto(LatinPack,MandarinPack),
        BrowserByteSource { asset->calls.add(asset.name);source.load(asset) },
        cacheNamespace="web-optional-paragraph",cachePolicy=BrowserCachePolicy.Required)
    val raw=fetchPcm("/pcm","06cc04ae48489b7b21000a2c3bfb6f21d687757791824dd16a5288998aaeed3f").await<JsAny>()
    val en=FloatArray(pcmSize(raw)){pcmSample(raw,it)}
    val latin=LatinPack.assets.single()
    val vad=CommonPack.assets.single{it.role==ModelRole.VAD}
    val lid=CommonPack.assets.single{it.role==ModelRole.LID}
    val para=ParagraphPack.assets.single()
    lateinit var baseline:List<TimedText>
    withTinyAsr(config){asr->
        baseline=asr.transcribe(PcmSource.fromSamples(en),Language.auto()).units
        check(baseline.size==17 && calls.size==3 && calls.toSet()==setOf(latin.name,vad.name,lid.name))
    }
    withTinyAsr(config.copy(models=ModelSet.auto(LatinPack,MandarinPack,shared=listOf(ParagraphPack)))){asr->
        check(calls.size==3) // detector cache hit, paragraph not admitted
        check(asr.transcribe(PcmSource.fromSamples(FloatArray(1600)),Language.auto()).completion==Completion.NO_SPEECH)
        check(calls.size==3) // no selected ASR on silence
        val actual=asr.transcribe(PcmSource.fromSamples(en),Language.auto())
        check(actual.completion==Completion.SPEECH && words(actual.units)==words(baseline))
        check(calls.size==4 && calls.last()==para.name)
    }
    val fetched=restoreResourceRequests(guard).split(",")
    check(fetched.size==4 && fetched.toSet()==setOf(
        "/tinyasr-models/common/${vad.name}.pack",
        "/tinyasr-models/common/${lid.name}.pack",
        "/tinyasr-models/latin/${latin.name}.pack",
        "/tinyasr-models/paragraph/${para.name}.pack"))
    succeeded(baseline.size,calls.size)
}
