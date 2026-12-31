package io.github.ictimon.tinyasr.audio.proposal

import kotlinx.cinterop.*
import io.github.ictimon.tinyasr.desktop.capi.*

@OptIn(ExperimentalForeignApi::class)
private object DesktopNative : DesktopCalls {
    override fun version():Int=tc_version()
    override fun create(rate:Int,channels:Int,capacity:Int):Long=memScoped {
        val token=alloc<ULongVar>()
        val r=tc_create_fake(rate.toUInt(),channels.toUInt(),capacity.toUInt(),token.ptr).toInt()
        if(r==DesktopResult.OK)token.value.toLong() else -r.toLong()
    }
    override fun start(token:Long):Int=tc_start(token.toULong()).toInt()
    override fun pushFake(token:Long,firstFrame:Long,interleaved:FloatArray,frames:Int):Int {
        if(interleaved.isEmpty() || interleaved.size>4096*8 || frames !in 1..4096)
            return tc_fake_push(token.toULong(),firstFrame.toULong(),null,0u,0u).toInt()
        return interleaved.usePinned {
            tc_fake_push(token.toULong(),firstFrame.toULong(),it.addressOf(0),
                interleaved.size.toUInt(),frames.toUInt()).toInt()
        }
    }
    override fun read(token:Long,destination:FloatArray,metadata:LongArray):Int {
        if(metadata.size!=2)return DesktopResult.INVALID_ARGUMENT
        metadata.fill(0)
        if(destination.size !in 1..4096)return DesktopResult.INVALID_ARGUMENT
        return memScoped {
            val packet=alloc<tc_packet>()
            val r=destination.usePinned {
                tc_read(token.toULong(),it.addressOf(0),destination.size.toUInt(),packet.ptr).toInt()
            }
            metadata[0]=packet.first_frame.toLong()
            metadata[1]=packet.frames.toLong()
            r
        }
    }
    override fun status(token:Long):Int=tc_status(token.toULong()).toInt()
    override fun seal(token:Long):Int=tc_seal(token.toULong()).toInt()
    override fun abort(token:Long,reason:Int):Int=tc_abort(token.toULong(),reason.toUInt()).toInt()
    override fun close(token:Long,terminal:IntArray):Int {
        if(terminal.size!=1)return DesktopResult.INVALID_ARGUMENT
        return memScoped {
            val receipt=alloc<UIntVar>()
            val r=tc_close(token.toULong(),receipt.ptr).toInt()
            terminal[0]=receipt.value.toInt()
            r
        }
    }
}
internal actual fun desktopHarnessCalls():DesktopCalls=DesktopNative
