package io.github.ictimon.tinyasr.audio.proposal

import kotlinx.cinterop.*
import io.github.ictimon.tinyasr.desktop.capi.*

@OptIn(ExperimentalForeignApi::class)
private object MacNative:MacCalls {
    override fun version()=tc_version()
    override fun prepare(format:IntArray):Long {
        if(format.size!=2)return -DesktopResult.INVALID_ARGUMENT.toLong()
        return memScoped {
            val token=alloc<ULongVar>();val info=alloc<tc_mac_format>()
            val r=tc_mac_prepare(token.ptr,info.ptr).toInt()
            if(r==DesktopResult.OK){format[0]=info.rate.toInt();format[1]=info.channels.toInt();token.value.toLong()}
            else -r.toLong()
        }
    }
    override fun start(token:Long)=tc_mac_start(token.toULong()).toInt()
    override fun read(token:Long,destination:FloatArray,metadata:LongArray):Int {
        if(metadata.size!=2)return DesktopResult.INVALID_ARGUMENT
        metadata.fill(0)
        if(destination.size !in 1..4096)return DesktopResult.INVALID_ARGUMENT
        return memScoped {
            val packet=alloc<tc_packet>()
            val r=destination.usePinned {tc_mac_read(token.toULong(),it.addressOf(0),destination.size.toUInt(),packet.ptr).toInt()}
            metadata[0]=packet.first_frame.toLong();metadata[1]=packet.frames.toLong();r
        }
    }
    override fun status(token:Long)=tc_mac_status(token.toULong()).toInt()
    override fun seal(token:Long)=tc_mac_stop(token.toULong()).toInt()
    override fun abort(token:Long,reason:Int)=tc_mac_abort(token.toULong(),reason.toUInt()).toInt()
    override fun close(token:Long,terminal:IntArray):Int {
        if(terminal.size!=1)return DesktopResult.INVALID_ARGUMENT
        return memScoped {
            val receipt=alloc<UIntVar>()
            val r=tc_mac_close(token.toULong(),receipt.ptr).toInt()
            terminal[0]=receipt.value.toInt();r
        }
    }
}
internal actual fun macHarnessCalls():MacCalls=MacNative
