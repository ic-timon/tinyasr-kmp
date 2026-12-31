@file:OptIn(kotlinx.cinterop.ExperimentalForeignApi::class)

import kotlinx.cinterop.*
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.*
import platform.Foundation.NSBundle
import platform.posix.*
import io.github.ictimon.tinyasr.*
import io.github.ictimon.tinyasr.packs.*

private fun physical(path:String):String=memScoped {
    val result=allocArray<ByteVar>(PATH_MAX)
    realpath(path,result)?.toKString() ?: error("owned simulator path unavailable")
}

// A standalone simulator process, not a UIApplication launch. The harness
// passes only the explicitly installed project app bundle and its data root.
fun main(args:Array<String>)=runBlocking {
    require(args.size==2)
    val bundle=NSBundle.bundleWithPath(physical(args[0])) ?: error("missing owned application bundle")
    val resource=physical(bundle.resourcePath ?: error("missing application resources"))
    val storePath=physical(args[1])+"/tinyasr-sdk-cli-models"
    check(mkdir(storePath,448u)==0)
    val packs=AppleModelPacks(bundle)
    val models=ModelStore(storePath).install(ModelSet.auto(packs.latin))
    val samples=pcmFile("$resource/en.f32le")
    check(samples.size==120640)
    var owner:TinyAsr?=null
    var fileUnits=0
    var liveUnits=0
    withTinyAsr(models){asr->
        owner=asr
        check(asr.capabilities.upstreamApiVersion==10 && asr.capabilities.supportsLanguageDetection)
        val file=asr.transcribe(PcmSource.fromSamples(samples),Language.English)
        check(file.completion==Completion.SPEECH && file.units.isNotEmpty())
        val auto=asr.recognize(PcmSource.fromSamples(samples)).toList()
        val direct=asr.recognize(PcmSource.fromSamples(samples),Language.English).toList()
        check(auto.last().language==Language.English.code && auto.last().completion==Completion.SPEECH)
        check(auto.last().confirmed==direct.last().confirmed)
        check(auto.zipWithNext().all{(a,b)->a.revision<b.revision})
        check(auto.count{it.completion!=null}==1)
        fileUnits=file.units.size;liveUnits=auto.last().confirmed.size
        coroutineScope {
            val admitted=CompletableDeferred<Unit>()
            var terminal=false
            val pending=launch{
                asr.recognize(PcmSource.singleUse(flow{
                    emit(PcmChunk.copyOf(0,samples.copyOf(1600)))
                    admitted.complete(Unit)
                    awaitCancellation()
                }),Language.English).collect{if(it.completion!=null)terminal=true}
            }
            withTimeout(10_000){admitted.await()}
            pending.cancelAndJoin()
            check(!terminal)
        }
        val reuse=asr.transcribe(PcmSource.fromSamples(FloatArray(1600)),Language.English)
        check(reuse.completion==Completion.NO_SPEECH)
    }
    check(runCatching{owner!!.transcribe(PcmSource.fromSamples(samples),Language.English)}.exceptionOrNull() is AsrException.Closed)
    println("PASS abi=10 fileUnits=$fileUnits liveUnits=$liveUnits autoExact=true cancelNoTerminal=true reuseSilence=true closed=true")
}
