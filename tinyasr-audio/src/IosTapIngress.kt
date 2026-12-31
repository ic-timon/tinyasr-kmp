@file:OptIn(kotlin.concurrent.atomics.ExperimentalAtomicApi::class)
package io.github.ictimon.tinyasr.audio

import kotlin.concurrent.atomics.AtomicBoolean
import kotlin.concurrent.atomics.AtomicReference

internal enum class IosTapMode { Running, Stop, Abort }

/** Only the owned producer can fill this preallocated scratch; callbacks
 * cannot take locks, suspend, query host permission, or send Flow events.
 * Begin and end bracket all access to transient native buffer data. */
internal class IosTapIngress(val format: NativeAudioFormat) {
    private val mode = AtomicReference(IosTapMode.Running)
    private val active = AtomicBoolean(false)
    private val sticky = AtomicReference<CaptureFault?>(null)
    // iOS SDK tap requests support 100–400ms; 48kHz at 400ms is
    // 19200 frames. Keep one atomic whole-block admission, not a split.
    private val maxFrames = format.rate * 4 / 10
    val ring = NativeAudioRing(format,32768,maxFrames)
    val buffer = FloatArray(maxFrames * format.channels)
    private var nextFrame = 0L
    private var expectedTime = 0L
    private var hasExpectedTime = false
    private var frames = 0
    private var time = 0L
    val fault:CaptureFault? get()=sticky.load() ?: ring.fault
    val running:Boolean get()=mode.load()==IosTapMode.Running
    val callbackActive:Boolean get()=active.load()

    fun stop() { mode.compareAndSet(IosTapMode.Running,IosTapMode.Stop) }
    fun abort() { mode.store(IosTapMode.Abort);ring.abort() }
    fun fail(reason:CaptureFault) { sticky.compareAndSet(null,reason);abort() }
    fun begin(sampleTime:Long, timeValid:Boolean, count:Int):Boolean {
        if(!running)return false
        if(!active.compareAndSet(false,true)){
            if(running)fail(CaptureFault.InvalidPcm)
            return false
        }
        if(!running){active.store(false);return false}
        if(!timeValid || count !in 1..maxFrames ||
            sampleTime>Long.MAX_VALUE-count || nextFrame>Long.MAX_VALUE-count ||
            (hasExpectedTime && expectedTime!=sampleTime)){
            fail(CaptureFault.InvalidPcm);active.store(false);return false
        }
        time=sampleTime;frames=count
        return true
    }
    fun commit() {
        // Already-admitted callback may publish during a normal stop; an
        // abort invalidates all queued data. Native pointer is no longer needed.
        when(ring.offer(nextFrame,buffer,0,frames)) {
            OfferResult.Accepted -> { nextFrame+=frames;expectedTime=time+frames;hasExpectedTime=true }
            OfferResult.Overrun -> fail(CaptureFault.Overrun)
            OfferResult.InvalidPcm -> fail(CaptureFault.InvalidPcm)
            OfferResult.Aborted,OfferResult.Stopped -> Unit
        }
    }
    fun end() { active.store(false) }
}
