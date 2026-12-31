@file:OptIn(kotlinx.cinterop.ExperimentalForeignApi::class)

import kotlinx.cinterop.*
import io.github.ictimon.tinyasr.audio.proposal.*
import io.github.ictimon.tinyasr.desktop.capi.*

private fun writeResult(output:CPointer<ByteVar>?,capacity:ULong,result:String){
    if(output==null || capacity !in 2uL..1024uL)return
    val bytes=result.encodeToByteArray()
    val n=minOf(bytes.size,capacity.toInt()-1)
    for(i in 0 until n)output[i]=bytes[i]
    output[n]=0
}
private fun runTask(output:CPointer<ByteVar>?,capacity:ULong){
    if(output==null || capacity !in 2uL..1024uL)return
    // An exception must not cross the native C callback boundary.
    val result=try {
        ForegroundValidationTask.run(object:ForegroundSignals{
            override fun cached()=tc_native_cached_signal()
            override fun observe()=tc_native_observe_signal()
            override fun admit(phase:Int)=tc_native_admit_signal(phase)
            override fun stop()=tc_native_stop_requested()!=0
            override fun notePhase(phase:ForegroundPhase)=tc_native_note_phase(phase.hostCode)
        },macHarnessCalls(),"Native"){it.toString()}
    }catch(_:Throwable){"Native task failed; no successful capture."}
    writeResult(output,capacity,result)
}
private fun smokeTask(output:CPointer<ByteVar>?,capacity:ULong){
    val result=try {
        check(tc_native_cached_signal()==DesktopResult.STALE)
        val calls=macHarnessCalls()
        check(calls.version()==1 && calls.status(0)==DesktopResult.STALE)
        // Actual static synthetic ring and same shared diagnostic task,
        // in this C worker callback, never enters a real driver call.
        val fake=desktopHarnessCalls()
        var closed=0
        val synthetic=object:MacCalls,DesktopCalls by fake{
            override fun create(rate:Int,channels:Int,capacity:Int)=fake.create(rate,channels,capacity)
            override fun pushFake(token:Long,firstFrame:Long,interleaved:FloatArray,frames:Int)=fake.pushFake(token,firstFrame,interleaved,frames)
            override fun prepare(format:IntArray):Long{
                format[0]=48000;format[1]=1;return fake.create(48000,1,4096)
            }
            override fun start(token:Long):Int{
                check(fake.start(token)==DesktopResult.OK)
                return fake.pushFake(token,0,FloatArray(480){.125f},480)
            }
            override fun close(token:Long,terminal:IntArray):Int{
                closed++;return fake.close(token,terminal)
            }
        }
        val result=ForegroundValidationTask.run(object:ForegroundSignals{
            override fun cached()=DesktopResult.OK
            override fun observe()=DesktopResult.OK
            override fun admit(phase:Int)=DesktopResult.OK
            override fun stop()=true
        },synthetic,"Native"){it.toString()}
        check(result.startsWith("Released Native. 160 16 kHz mono frames") &&
            result.contains("Native input 480 frames.") && closed==1)
        "PASS Native static invalid-token and synthetic task"
    }catch(_:Throwable){"FAIL Native static CLI smoke"}
    writeResult(output,capacity,result)
}

fun main(args:Array<String>){
    if(args.contentEquals(arrayOf("--no-device-smoke"))){
        check(tc_native_run_smoke(staticCFunction(::smokeTask))==0)
        println("PASS Native static invalid-token and synthetic task via distinct C worker")
        return
    }
    require(args.isEmpty()){"Unsupported validation argument"}
    check(tc_native_run_ui(staticCFunction(::runTask))==0)
}
