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
@JsFun("(f,l,e,n)=>{globalThis.workerSmoke={ok:true,value:{fileChanged:f,liveChanged:l,eou:e,newlines:n}};}")
private external fun succeeded(f:Boolean,l:Boolean,e:Int,n:Int)
@JsFun("(message)=>{globalThis.workerSmoke={ok:false,error:message};}")
private external fun failed(message:String)
fun main() {
    MainScope().launch {
        try { runSmoke() }
        catch (failure: Throwable) { failed(failure.toString()) }
    }
}
private fun words(units:List<TimedText>)=units.filterNot { it.text=="\n"||it.text=="\n\n" }
private suspend fun runSmoke()=coroutineScope {
    val latin=PackAsset(ModelRole.ASR,"en-es-it-pt.tzf.gz",36923569,
        "93d31b5893148bc52012611ad0075fd84d1b51eee5b32bac8fca39fa1c8afdf3",
        ModelEncoding(32201841,"7f2dcfcf16abd076769291aff538afa48ae08697c1ec69b90c7b9896f28b2e20"))
    val vad=PackAsset(ModelRole.VAD,"silero_vad.onnx.gz",2204103,
        "f6f4407b41e05e277e7f5cfd9b9ae957b1dfe763c6076a934734c0b448e09b31",
        ModelEncoding(1936861,"4f4fd094f7d05a852d037c5c190c91fd2c0b87047f4f788da63ad7322e7fbc13"))
    val lid=PackAsset(ModelRole.LID,"tinylid.bin.gz",4443098,
        "fd4535843d26625a3267b5ca269e145007c62188da718672930bb409653e64bc",
        ModelEncoding(3877996,"40237963d6012b31ac8a62a3efe887f0a1a1a07ed6dd99bf0b3e48b739029876"))
    val para=PackAsset(ModelRole.PARAGRAPH,"tinypar.tpar.gz",809036,
        "0a1d94dd4580a67ba3a38946ff66681e2640bf02e411604410a12b6103896ac9",
        ModelEncoding(714826,"cc84c450dd4e4fd84932e09f1e4154cced22ce2026a2e949d26ceeca072a4d50"))
    val languages=listOf("en","es","it","pt").map(::LanguageCode)
    val blob=BrowserBytes.fromBlob(fetchBlob("/wasm").await<JsAny>())
    val calls=mutableListOf<PackAsset>()
    val source=BrowserByteSource { asset->
        calls.add(asset)
        val path=when(asset){latin->"/asr-gzip";vad->"/vad-gzip";lid->"/lid-gzip";para->"/paragraph-gzip";else->error("wrong asset")}
        BrowserBytes.fromBlob(fetchBlob(path).await<JsAny>())
    }
    val plain=BrowserTinyAsrConfig("/kotlin-bridge.mjs","/worker.mjs",blob,
        ModelPack("plain-web",languages,listOf(latin,vad)),source,"typed-context-smoke",BrowserCachePolicy.Required)
    val formatCommon=ModelPack("format-common",assets=listOf(vad,lid,para))
    val formatSet=ModelSet.auto(ModelPack("format-latin",languages,listOf(latin),listOf(formatCommon)))
    val formatted=BrowserModelSetConfig(plain.moduleUrl,plain.workerUrl,blob,formatSet,source,
        plain.cacheNamespace,plain.cachePolicy)
    val raw=fetchPcm("/pcm","06cc04ae48489b7b21000a2c3bfb6f21d687757791824dd16a5288998aaeed3f").await<JsAny>()
    val en=FloatArray(pcmSize(raw)){pcmSample(raw,it)}
    val silent=FloatArray(32000)
    val repeated=en+silent+en
    val context=RecognitionContext(title="Three people",description="Car accident",caption="Threelandia",score=6f)
    val clear=RecognitionContext(title="",description="",caption="",score=-1f)
    var fileChanged=false
    var liveChanged=false
    lateinit var plainFile:List<TimedText>
    lateinit var plainLive:List<RecognitionUpdate>
    lateinit var biasedFile:List<TimedText>
    withTinyAsr(plain){asr->
        suspend fun file(options:TranscriptionOptions=TranscriptionOptions(),pcm:FloatArray=en)=
            asr.transcribe(PcmSource.fromSamples(pcm),Language.English,options).units
        suspend fun live(options:StreamingOptions=StreamingOptions(),pcm:FloatArray=en)=
            asr.recognize(PcmSource.fromSamples(pcm),Language.English,options).toList()
        val baseline=file()
        biasedFile=file(TranscriptionOptions(context=context))
        fileChanged=biasedFile!=baseline
        check(fileChanged && file(TranscriptionOptions(context=clear))==baseline && file()==baseline)
        val baselineLive=live().last().confirmed
        liveChanged=live(StreamingOptions(context=context)).last().confirmed!=baselineLive
        check(liveChanged && live(StreamingOptions(context=clear)).last().confirmed==baselineLive && live().last().confirmed==baselineLive)
        plainFile=file(pcm=repeated);plainLive=live(pcm=repeated)
        check(calls.toSet()==setOf(latin,vad) && calls.size==2)
    }
    var eou=0
    var newlines=0
    withTinyAsr(formatted){asr->
        check(calls.size==3 && calls.last()==lid) // no paragraph load before selected ASR
        var starts=0
        val once=PcmSource.singleUse(flow{starts++;emit(PcmChunk.copyOf(0,silent))})
        check(runCatching {asr.transcribe(once,Language.auto(),TranscriptionOptions(context=RecognitionContext(score=Float.NaN)))}.exceptionOrNull() is AsrException.InvalidInput)
        check(runCatching {asr.transcribeChunks(once,Language.auto(),TranscriptionOptions(context=RecognitionContext(title="x\u0000"))).toList()}.exceptionOrNull() is AsrException.InvalidInput)
        check(runCatching {asr.recognize(once,Language.auto(),StreamingOptions(context=RecognitionContext(title="粵".repeat(1366)))).toList()}.exceptionOrNull() is AsrException.InvalidInput)
        check(starts==0 && asr.transcribe(once,Language.auto()).completion==Completion.NO_SPEECH && starts==1)
        val auto=asr.transcribe(PcmSource.fromSamples(en),Language.auto(),TranscriptionOptions(context=context))
        check(auto.completion==Completion.SPEECH && words(auto.units)==words(biasedFile))
        val f=asr.transcribe(PcmSource.fromSamples(repeated),Language.English)
        val live=asr.recognize(PcmSource.fromSamples(repeated),Language.English).toList()
        check(f.completion==Completion.SPEECH && live.last().completion==Completion.SPEECH)
        check(words(f.units)==words(plainFile) && words(live.last().confirmed)==words(plainLive.last().confirmed))
        val actualEou=live.flatMap{it.endOfUtterances}
        check(actualEou.isNotEmpty() && actualEou==plainLive.flatMap{it.endOfUtterances})
        check(live.zipWithNext().all {(a,b)->a.revision<b.revision} && live.count{it.completion!=null}==1)
        eou=actualEou.size;newlines=f.units.size-words(f.units).size+live.last().confirmed.size-words(live.last().confirmed).size
        check(calls.size==4 && calls.toSet()==setOf(latin,vad,lid,para))
    }
    succeeded(fileChanged,liveChanged,eou,newlines)
}
