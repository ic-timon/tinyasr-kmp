package io.github.ictimon.tinyasr.audio.proposal

import kotlinx.coroutines.*
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.collect
import kotlin.concurrent.atomics.*
import kotlin.math.sqrt

internal enum class ForegroundPhase(val hostCode:Int){
    DriverStarted(512),DrainRequested(1024),ReleaseEntered(2048),ReleaseSettled(4096),
}
internal interface ForegroundSignals {
    fun cached():Int
    fun observe():Int
    fun admit(phase:Int):Int
    fun stop():Boolean
    /** Optional nonthrowing diagnostic marker; no permission/device action. */
    fun notePhase(phase:ForegroundPhase) {}
}

/** Shared diagnostic task, not a public capture API or packaged loader. */
internal object ForegroundValidationTask {
    private fun fault(code:Int):CaptureFault?=when(code){
        DesktopResult.OK->null
        DesktopResult.ABORTED->CaptureFault.Cancelled
        else->DesktopResult.fault(code)?:CaptureFault.BackendFailure
    }
    private enum class PreparationRelease { NoResource, Unestablished, Acquired, Released, Failed }
    @OptIn(ExperimentalAtomicApi::class)
    fun run(signals:ForegroundSignals,native:MacCalls,label:String,renderRms:(Double)->String):String {
        fun note(phase:ForegroundPhase){
            // Diagnostics may never change acquisition/cleanup settlement.
            runCatching{signals.notePhase(phase)}
        }
        val preparationRelease=AtomicReference(PreparationRelease.NoResource)
        var microphone:Microphone?=null
        val nativeFrames=AtomicLong(0)
        var count=0L
        var sum=0.0
        val format=IntArray(2)
        val startedAt=AtomicReference<kotlin.time.TimeMark?>(null)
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
                preparationRelease.store(PreparationRelease.Unestablished)
                val token=native.prepare(output)
                if(token>0){
                    preparationRelease.store(PreparationRelease.Acquired)
                    output.copyInto(format)
                }
                return token
            }
            override fun start(token:Long):Int {
                val result=signals.admit(8)
                if(result==DesktopResult.ABORTED)throw CancellationException("Explicit host cancel before start")
                if(result!=DesktopResult.OK)return result
                val started=native.start(token)
                if(started==DesktopResult.OK){
                    startedAt.store(kotlin.time.TimeSource.Monotonic.markNow())
                    note(ForegroundPhase.DriverStarted)
                }
                return started
            }
            override fun read(token:Long,destination:FloatArray,metadata:LongArray):Int {
                val result=native.read(token,destination,metadata)
                if(result==DesktopResult.OK && metadata[1]>0)nativeFrames.addAndFetch(metadata[1])
                return result
            }
            override fun close(token:Long,terminal:IntArray):Int {
                note(ForegroundPhase.ReleaseEntered)
                return try {
                    val result=native.close(token,terminal)
                    preparationRelease.store(if(result==DesktopResult.OK)PreparationRelease.Released else PreparationRelease.Failed)
                    result
                }catch(failure:Throwable){
                    preparationRelease.store(PreparationRelease.Failed)
                    throw failure
                }finally{note(ForegroundPhase.ReleaseSettled)}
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
                                val started=checkNotNull(startedAt.load())
                                while(!signals.stop() && started.elapsedNow().inWholeMilliseconds<5000)delay(5)
                                note(ForegroundPhase.DrainRequested)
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
            val frames=nativeFrames.load()
            check(count==RationalResampler.expectedFrames(frames,format[0]))
            val nativeSummary=if(label=="Native")" Native input $frames frames." else ""
            "Released $label. $count 16 kHz mono frames, input ${format[0]} Hz / ${format[1]} channels, RMS ${renderRms(sqrt(sum/count))}.$nativeSummary No raw data stored."
        }catch(failure:Throwable){
            val result=microphone?.state?.value
            val terminal=result?.outcome ?: when(failure){
                is CancellationException -> CaptureFault.Cancelled
                is CaptureException -> failure.fault
                else -> "Failed"
            }
            val release=result?.release?.toString() ?: when(preparationRelease.load()){
                PreparationRelease.NoResource -> "no resource acquired"
                PreparationRelease.Released -> "Released"
                PreparationRelease.Failed -> "Failed"
                else -> "not established"
            }
            "$label no successful capture. Terminal $terminal, release $release. Aggregate discarded."
        }
    }
}
