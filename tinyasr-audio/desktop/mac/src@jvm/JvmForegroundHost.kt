package tinyasr.audio.proposal

import kotlinx.coroutines.*
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.collect
import kotlin.math.sqrt

internal interface JvmForegroundSignals {
    fun cached():Int
    fun observe():Int
    fun admit(phase:Int):Int
    fun stop():Boolean
}

/** Internal AppKit worker invocation. No main or passive capture entry. */
internal object JvmForegroundHost {
    @JvmStatic external fun cachedSignal():Int
    @JvmStatic external fun observeSignal():Int
    @JvmStatic external fun admitSignal(phase:Int):Int
    @JvmStatic external fun stopRequested():Boolean
    private fun fault(code:Int):CaptureFault?=when(code){
        DesktopResult.OK->null
        DesktopResult.ABORTED->CaptureFault.Cancelled
        else->DesktopResult.fault(code)?:CaptureFault.BackendFailure
    }
    @JvmStatic fun smoke():String {
        check(cachedSignal()==DesktopResult.STALE)
        check(MacJni.version()==1 && MacJni.status(0)==DesktopResult.STALE)
        return "PASS JVM embedded actual native invalid-token smoke"
    }
    @JvmStatic fun run():String = runTask(object:JvmForegroundSignals{
        override fun cached()=cachedSignal()
        override fun observe()=observeSignal()
        override fun admit(phase:Int)=admitSignal(phase)
        override fun stop()=stopRequested()
    },MacJni)
    private enum class PreparationRelease { NoResource, Unestablished, Acquired, Released, Failed }
    internal fun runTask(signals:JvmForegroundSignals,native:MacCalls):String {
        val preparationRelease=java.util.concurrent.atomic.AtomicReference(PreparationRelease.NoResource)
        var microphone:Microphone?=null
        var count=0L
        var sum=0.0
        val format=IntArray(2)
        val startedAt=java.util.concurrent.atomic.AtomicReference<kotlin.time.TimeMark?>()
        val state=MutableStateFlow(MacAccess(PermissionObservation.Granted,true))
        val host=object:MacHostAccess {
            override val snapshot:StateFlow<MacAccess> =state
            override fun captureFault():CaptureFault?=state.value.terminal?:fault(signals.cached())
            override suspend fun requestForUserAction():MacAccess {
                val f=fault(signals.observe())
                if(f!=null)state.value=state.value.copy(terminal=f)
                return state.value
            }
        }
        val gated=object:MacCalls by native {
            override fun prepare(output:IntArray):Long {
                val result=signals.admit(4)
                if(result==DesktopResult.ABORTED)throw CancellationException("Explicit host cancel before prepare")
                if(result!=DesktopResult.OK)return -result.toLong()
                preparationRelease.set(PreparationRelease.Unestablished)
                val token=native.prepare(output)
                if(token>0){
                    preparationRelease.set(PreparationRelease.Acquired)
                    output.copyInto(format)
                }
                return token
            }
            override fun start(token:Long):Int {
                val result=signals.admit(8)
                if(result==DesktopResult.ABORTED)throw CancellationException("Explicit host cancel before start")
                if(result!=DesktopResult.OK)return result
                val started=native.start(token)
                if(started==DesktopResult.OK)startedAt.set(kotlin.time.TimeSource.Monotonic.markNow())
                return started
            }
            override fun close(token:Long,terminal:IntArray):Int {
                return try {
                    val result=native.close(token,terminal)
                    preparationRelease.set(if(result==DesktopResult.OK)PreparationRelease.Released else PreparationRelease.Failed)
                    result
                }catch(failure:Throwable){
                    preparationRelease.set(PreparationRelease.Failed)
                    throw failure
                }
            }
        }
        return try {
            runBlocking {
                val owner=coroutineContext.job
                val watcher=launch(Dispatchers.Default){
                    while(isActive){
                        val f=fault(signals.observe())
                        if(f!=null){
                            state.value=state.value.copy(terminal=f)
                            if(f==CaptureFault.Cancelled)owner.cancel(CancellationException("Explicit host cancel"))
                            break
                        }
                        delay(5)
                    }
                }
                try {
                    MicrophoneHost(MacCaptureBackend(host,gated)).withMicrophone { mic ->
                        microphone=mic
                        coroutineScope {
                            val stop=launch{
                                val started=checkNotNull(startedAt.get())
                                while(!signals.stop() && started.elapsedNow().inWholeMilliseconds<5000)delay(5)
                                mic.stop()
                            }
                            try{mic.chunks.collect{chunk->
                                val samples=chunk.copySamples()
                                try{for(s in samples)sum+=s.toDouble()*s;count+=samples.size}
                                finally{samples.fill(0f)}
                            }}finally{stop.cancelAndJoin()}
                        }
                    }
                }finally{watcher.cancelAndJoin()}
            }
            val result=checkNotNull(microphone).state.value
            check(result.outcome==CaptureOutcome.Delivered(count) && result.release==CaptureRelease.Released && count>0)
            "Released JVM. $count 16 kHz mono frames, input ${format[0]} Hz / ${format[1]} channels, RMS %.6f. No raw data stored.".format(java.util.Locale.ROOT,sqrt(sum/count))
        }catch(failure:Throwable){
            val result=microphone?.state?.value
            val terminal=result?.outcome ?: when(failure){
                is CancellationException -> CaptureFault.Cancelled
                is CaptureException -> failure.fault
                else -> "Failed"
            }
            val release=result?.release?.toString() ?: when(preparationRelease.get()){
                PreparationRelease.NoResource -> "no resource acquired"
                PreparationRelease.Released -> "Released"
                PreparationRelease.Failed -> "Failed"
                else -> "not established"
            }
            "JVM no successful capture. Terminal $terminal, release $release. Aggregate discarded."
        }
    }
}
