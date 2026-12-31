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
@JsFun("(en,zh,calls)=>{globalThis.workerSmoke={ok:true,value:{en,zh,calls}};}")
private external fun succeeded(en:String,zh:String,calls:Int)
@JsFun("(message)=>{globalThis.workerSmoke={ok:false,error:message};}")
private external fun failed(message:String)
@JsFun("() => {const original=globalThis.Worker;let count=0;globalThis.Worker=class {constructor(){count++;throw Error('unexpected Worker admission');}};return {restore:()=>{globalThis.Worker=original;return count;}};}")
private external fun guardWorkerForTest():JsAny
@JsFun("(guard)=>guard.restore()")
private external fun restoreWorkerForTest(guard:JsAny):Int

fun main() {
    MainScope().launch {
        try { runSmoke() }
        catch (failure: Throwable) { failed(failure.toString()) }
    }
}
private suspend fun runSmoke() = coroutineScope {
    val latin = PackAsset(ModelRole.ASR, "en-es-it-pt.tzf.gz",36923569,
        "93d31b5893148bc52012611ad0075fd84d1b51eee5b32bac8fca39fa1c8afdf3",
        ModelEncoding(32201841,"7f2dcfcf16abd076769291aff538afa48ae08697c1ec69b90c7b9896f28b2e20"))
    val mandarin = PackAsset(ModelRole.ASR,"zh.tzf.gz",49852403,
        "77e634e6b16298862169df056b9f279dc9d4fd13f982eccc4f690c86a35e1bdd",
        ModelEncoding(37248428,"533cd1ccf30fc6f4e0308dfa81f80f0323bacc51a927c1850a24e7a8e176bb59"))
    val vad = PackAsset(ModelRole.VAD,"silero_vad.onnx.gz",2204103,
        "f6f4407b41e05e277e7f5cfd9b9ae957b1dfe763c6076a934734c0b448e09b31",
        ModelEncoding(1936861,"4f4fd094f7d05a852d037c5c190c91fd2c0b87047f4f788da63ad7322e7fbc13"))
    val lid = PackAsset(ModelRole.LID,"tinylid.bin.gz",4443098,
        "fd4535843d26625a3267b5ca269e145007c62188da718672930bb409653e64bc",
        ModelEncoding(3877996,"40237963d6012b31ac8a62a3efe887f0a1a1a07ed6dd99bf0b3e48b739029876"))
    val common=ModelPack("web-common-vad-lid",assets=listOf(vad,lid))
    val latinPack=ModelPack("web-latin",listOf("en","es","it","pt").map(::LanguageCode),listOf(latin),listOf(common))
    val mandarinPack=ModelPack("web-mandarin",listOf("zh-Hans","zh-Hant").map(::LanguageCode),listOf(mandarin),listOf(common))
    val calls=mutableListOf<String>()
    val config=BrowserModelSetConfig("/kotlin-bridge.mjs","/worker.mjs",
        BrowserBytes.fromBlob(fetchBlob("/wasm").await<JsAny>()),
        ModelSet.auto(latinPack,mandarinPack),
        BrowserByteSource { asset->
            calls.add(asset.name)
            val path=when(asset){latin->"/asr-gzip";mandarin->"/zh-gzip";vad->"/vad-gzip";lid->"/lid-gzip";else->error("wrong asset")}
            BrowserBytes.fromBlob(fetchBlob(path).await<JsAny>())
        },cacheNamespace="typed-catalog-smoke",cachePolicy=BrowserCachePolicy.Required)
    val malformed=ModelPack("web-malformed",listOf(LanguageCode("bad!")),listOf(mandarin),listOf(common))
    val guard=guardWorkerForTest()
    try {
        check(runCatching {openTinyAsr(config.copy(models=ModelSet.auto(latinPack,malformed)))}.exceptionOrNull() is AsrException.InvalidInput)
        check(calls.isEmpty())
    } finally {check(restoreWorkerForTest(guard)==0)}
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
    succeeded(enText,zhText,calls.size)
}
