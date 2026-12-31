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
    realpath(path,result)?.toKString() ?: error("application resource unavailable")
}

/** Test-only private Swift/ObjC bridge; actual task SDK remains the ordinary
 * compiled KLIB dependency, not a new public SDK distribution API. */
class SdkProbe {
    fun runSdk(bundlePath:String,dataRoot:String):String {
        var stage="bundle"
        var fileCount=0
        var liveCount=0
        return try {
            runBlocking {
                val bundle=NSBundle.bundleWithPath(physical(bundlePath)) ?: error("missing app bundle")
                val resource=physical(bundle.resourcePath ?: error("missing app resources"))
                stage="store-create"
                val storePath=physical(dataRoot)+"/tinyasr-normal-host-models"
                check(mkdir(storePath,448u)==0)
                stage="store-install"
                val packs=AppleModelPacks(bundle)
                val models=ModelStore(storePath).install(ModelSet.auto(packs.latin))
                stage="pcm-size"
                val samples=pcmFile("$resource/en.f32le")
                check(samples.size==120640)
                var owner:TinyAsr?=null
                stage="engine-open"
                withTinyAsr(models){asr->
                    owner=asr
                    stage="abi"
                    check(asr.capabilities.upstreamApiVersion==10)
                    stage="file-task"
                    val file=asr.transcribe(PcmSource.fromSamples(samples),Language.English)
                    fileCount=file.units.size
                    stage="file-completion"
                    check(file.completion==Completion.SPEECH)
                    stage="live-auto-task"
                    val auto=asr.recognize(PcmSource.fromSamples(samples)).toList()
                    liveCount=auto.last().confirmed.size
                    stage="live-auto-completion"
                    check(auto.last().completion==Completion.SPEECH)
                    stage="live-auto-language"
                    check(auto.last().language==Language.English.code)
                    stage="live-exact-task"
                    val exact=asr.recognize(PcmSource.fromSamples(samples),Language.English).toList()
                    stage="live-exact-equality"
                    check(auto.last().confirmed==exact.last().confirmed)
                    stage="live-revision"
                    check(auto.zipWithNext().all{(a,b)->a.revision<b.revision})
                    stage="live-terminal"
                    check(auto.count{it.completion!=null}==1)
                    stage="silence-task"
                    val reuse=asr.transcribe(PcmSource.fromSamples(FloatArray(1600)),Language.English)
                    stage="silence-completion"
                    check(reuse.completion==Completion.NO_SPEECH)
                    stage="scope-release"
                }
                stage="post-close"
                check(runCatching{owner!!.transcribe(PcmSource.fromSamples(samples),Language.English)}.exceptionOrNull() is AsrException.Closed)
                "PASS abi=10 fileUnits=$fileCount liveUnits=$liveCount autoExact=true reuseSilence=true closed=true"
            }
        } catch(e:Throwable) {
            "FAIL SDK stage=$stage ${e::class.simpleName} fileUnits=$fileCount liveUnits=$liveCount"
        }
    }
}
