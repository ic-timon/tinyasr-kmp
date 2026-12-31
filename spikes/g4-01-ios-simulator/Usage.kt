@file:OptIn(kotlinx.cinterop.ExperimentalForeignApi::class, kotlin.experimental.ExperimentalNativeApi::class, kotlinx.cinterop.BetaInteropApi::class)

import kotlinx.cinterop.*
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.*
import platform.Foundation.*
import platform.UIKit.*
import platform.posix.*
import io.github.ictimon.tinyasr.*
import io.github.ictimon.tinyasr.packs.*

private fun physical(path:String):String=memScoped {
    val result=allocArray<ByteVar>(PATH_MAX)
    realpath(path,result)?.toKString() ?: error("private application path unavailable")
}

private val receipt get() = "${NSHomeDirectory()}/Documents/tinyasr-sdk-receipt.txt"

private fun record(value:String) {
    // Only fixed aggregate stage/outcome strings; no transcript or audio saved.
    val temporary=receipt+".part"
    val handle=fopen(temporary,"w") ?: error("cannot create private SDK receipt")
    try { check(fputs(value+"\n",handle)>=0) } finally { check(fclose(handle)==0) }
    check(rename(temporary,receipt)==0)
}

private suspend fun smoke() {
    val resource=physical(NSBundle.mainBundle.resourcePath ?: error("missing bundle"))
    val documents=physical("${NSHomeDirectory()}/Documents")
    val storePath="$documents/tinyasr-sdk-models"
    check(mkdir(storePath,0x1c0u)==0) // fresh, private, 0700
    val packs=AppleModelPacks(NSBundle.mainBundle)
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
    record("PASS abi=10 fileUnits=$fileUnits liveUnits=$liveUnits autoExact=true cancelNoTerminal=true reuseSilence=true closed=true")
}

// UI exists only to satisfy UIApplication lifecycle; no AVFoundation,
// permissions, microphone, playback, network or user interaction.
@ExportObjCClass("TinyAsrSDKProbeDelegate")
class TinyAsrSDKProbeDelegate : UIResponder(), UIApplicationDelegateProtocol {
    private var probeWindow:UIWindow?=null
    override fun application(application:UIApplication,didFinishLaunchingWithOptions:Map<Any?,*>?):Boolean {
        probeWindow=UIWindow(frame=UIScreen.mainScreen.bounds)
        probeWindow?.rootViewController=UIViewController()
        probeWindow?.makeKeyAndVisible()
        CoroutineScope(Dispatchers.Default).launch {
            try { record("RUNNING"); smoke() }
            catch(failure:Throwable){record("FAIL ${failure::class.simpleName}")}
        }
        return true
    }
}

fun main() {
    autoreleasepool {
        UIApplicationMain(0,null,null,"TinyAsrSDKProbeDelegate")
    }
}
