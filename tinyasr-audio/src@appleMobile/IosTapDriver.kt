@file:OptIn(kotlinx.cinterop.ExperimentalForeignApi::class)
package io.github.ictimon.tinyasr.audio

import kotlinx.cinterop.*
import platform.AVFAudio.*
import platform.Foundation.NSProcessInfo
import platform.Foundation.NSOperatingSystemVersion

/** Do not call until admitted explicit prepare by the host-ready gate. */
internal fun openIosTapDriver(admit:()->Unit):IosTapDriver {
    admit()
    val engine=AVAudioEngine()
    admit()
    val input=engine.inputNode
    admit()
    val observed=input.outputFormatForBus(0uL)
    val rate=observed.sampleRate
    val channels=observed.channelCount.toInt()
    if(channels==0)throw CaptureException(CaptureFault.DeviceUnavailable)
    if(rate !in listOf(16000.0,44100.0,48000.0) || channels !in 1..8 ||
        observed.commonFormat!=AVAudioPCMFormatFloat32 || observed.interleaved)
        throw CaptureException(CaptureFault.Unsupported)
    return object:IosTapDriver {
        override val format=NativeAudioFormat(rate.toInt(),channels)
        private var installed=false
        override fun start(ingress:IosTapIngress,admit:()->Unit) {
            // Nil format: use actual output format; validate every callback,
            // no SDK category/activation or implicit sample format changes.
            val block: AVAudioNodeTapBlock = tap@{buffer,time->
                val frames=buffer?.frameLength?.toInt()?:0
                val timestampValid=time!=null && time.sampleTimeValid
                val timestamp=if(time!=null)time.sampleTime else 0L
                if(ingress.begin(timestamp,timestampValid,frames)){
                    try{
                        val inputBuffer=buffer?:run{ingress.fail(CaptureFault.InvalidPcm);return@tap}
                        val actual=inputBuffer.format
                        if(actual.sampleRate!=rate || actual.channelCount.toInt()!=channels ||
                            actual.commonFormat!=AVAudioPCMFormatFloat32 || actual.interleaved){
                            ingress.fail(CaptureFault.DeviceLost)
                        }else{
                            val planes=inputBuffer.floatChannelData
                            if(planes==null)ingress.fail(CaptureFault.InvalidPcm)
                            else{
                                var valid=true
                                for(ch in 0 until channels){
                                    val plane=planes[ch]
                                    if(plane==null){valid=false;break}
                                    for(frame in 0 until frames)ingress.buffer[frame*channels+ch]=plane[frame]
                                }
                                if(valid)ingress.commit() else ingress.fail(CaptureFault.InvalidPcm)
                            }
                        }
                    }finally{ingress.end()}
                }
            }
            val requested=(format.rate/10).toUInt()
            val modern=NSProcessInfo.processInfo.isOperatingSystemAtLeastVersion(cValue<NSOperatingSystemVersion>{
                majorVersion=27;minorVersion=0;patchVersion=0
            })
            admit()
            if(modern){
                if(!input.installTapOnBus(0uL,requested,null,null,block))
                    throw CaptureException(CaptureFault.DeviceUnavailable)
            }else input.installTapOnBus(0uL,requested,null,block)
            installed=true
            admit()
            if(!engine.startAndReturnError(null))throw CaptureException(CaptureFault.BackendFailure)
        }
        override fun stop(){engine.stop()}
        override fun close(){if(installed){installed=false;input.removeTapOnBus(0uL)}}
    }
}
