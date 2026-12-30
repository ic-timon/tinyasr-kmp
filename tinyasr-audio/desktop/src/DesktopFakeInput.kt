package tinyasr.audio.proposal

import kotlin.concurrent.atomics.AtomicBoolean
import kotlin.concurrent.atomics.AtomicLong
import kotlin.concurrent.atomics.AtomicReference
import kotlin.concurrent.atomics.ExperimentalAtomicApi

/** Provisional internal bridge statuses, exact capture_bridge.h ABI 1. */
internal object DesktopResult {
    const val OK=0
    const val EMPTY=1
    const val DRAINED=2
    const val STOPPED=3
    const val ABORTED=4
    const val OVERRUN=5
    const val INVALID_PCM=6
    const val DEVICE_LOST=7
    const val INTERRUPTED=8
    const val PERMISSION_REVOKED=9
    const val NOT_STARTED=10
    const val STALE=11
    const val INVALID_ARGUMENT=12
    const val BAD_STATE=13
    const val UNSUPPORTED=14
    const val LIMIT=15
    const val NO_MEMORY=16
    const val PRIVACY_MUTED=17
    const val DRIVER_ERROR=18
    const val DEVICE_UNAVAILABLE=19
    const val PERMISSION_DENIED=20
    const val HOST_INACTIVE=21
    fun fault(status:Int):CaptureFault? = when(status) {
        OK,EMPTY,DRAINED,STOPPED,ABORTED,STALE -> null
        OVERRUN -> CaptureFault.Overrun
        INVALID_PCM -> CaptureFault.InvalidPcm
        DEVICE_LOST -> CaptureFault.DeviceLost
        INTERRUPTED -> CaptureFault.Interrupted
        PERMISSION_REVOKED -> CaptureFault.PermissionRevoked
        PRIVACY_MUTED -> CaptureFault.PrivacyMuted
        DEVICE_UNAVAILABLE -> CaptureFault.DeviceUnavailable
        PERMISSION_DENIED -> CaptureFault.PermissionDenied
        HOST_INACTIVE -> CaptureFault.HostInactive
        UNSUPPORTED -> CaptureFault.Unsupported
        else -> CaptureFault.BackendFailure
    }
}

/** Internal native ring calls; fake and actual host owner adapters are separate. */
internal interface DesktopCalls {
    fun version(): Int
    fun create(rate:Int,channels:Int,capacity:Int): Long
    fun start(token:Long):Int
    fun pushFake(token:Long,firstFrame:Long,interleaved:FloatArray,frames:Int):Int
    fun read(token:Long,destination:FloatArray,metadata:LongArray):Int
    fun status(token:Long):Int
    fun seal(token:Long):Int
    fun abort(token:Long,reason:Int):Int
    fun close(token:Long,terminal:IntArray):Int
}
internal expect fun desktopHarnessCalls():DesktopCalls

/**
 * Direct C mono ingress into the approved common data plane. No additional
 * Kotlin ring, VM callback, resampling or downmix. The native pointer never
 * appears in Kotlin; the positive token is a leased registry ID. C copies
 * into preallocated ring in callback; the worker reads a bounded array.
 */
@OptIn(ExperimentalAtomicApi::class)
internal class DesktopRingInput private constructor(
    override val format:NativeAudioFormat,
    private val calls:DesktopCalls,
    token:Long,
):MonoCaptureInput {
    private val handle=AtomicLong(token)
    private val reading=AtomicBoolean(false)
    private val localFault=AtomicReference<CaptureFault?>(null)
    private val metadata=LongArray(2)
    private var nextRead=0L

    companion object {
        /** Internal transfer only; the explicit host prepare already started the real driver. */
        fun adoptStarted(format:NativeAudioFormat,calls:DesktopCalls,token:Long):DesktopRingInput {
            require(token>0 && calls.version()==1)
            return DesktopRingInput(format,calls,token)
        }

        fun open(format:NativeAudioFormat,capacity:Int,calls:DesktopCalls=desktopHarnessCalls()):DesktopRingInput {
            check(calls.version()==1){"desktop capture ABI mismatch"}
            val token=calls.create(format.rate,format.channels,capacity)
            if(token<=0)throw CaptureException(DesktopResult.fault((-token).toInt())?:CaptureFault.BackendFailure)
            try {
                val result=calls.start(token)
                if(result!=DesktopResult.OK)throw CaptureException(DesktopResult.fault(result)?:CaptureFault.BackendFailure)
                return DesktopRingInput(format,calls,token)
            }catch(failure:Throwable){
                runCatching{calls.close(token,IntArray(1))}.exceptionOrNull()?.let { if(it!==failure)failure.addSuppressed(it) }
                throw failure
            }
        }
    }

    private fun status():Int {
        val token=handle.load()
        return if(token==0L) DesktopResult.STALE else calls.status(token)
    }
    override val fault:CaptureFault?
        get()=localFault.load()?:DesktopResult.fault(status())
    override val isAborted:Boolean get()=when(status()) {
        DesktopResult.ABORTED,DesktopResult.STALE->true
        else->false
    }
    override fun drained():Boolean=status()==DesktopResult.DRAINED

    /** Synthetic injected PCM only. No device can be created by this seam. */
    fun pushFake(firstFrame:Long,interleaved:FloatArray,frames:Int):Int {
        val token=handle.load()
        return if(token==0L)DesktopResult.STALE else calls.pushFake(token,firstFrame,interleaved,frames)
    }
    fun fakeFault(reason:Int):Int = signalFault(reason)
    fun signalFault(reason:Int):Int {
        val token=handle.load()
        return if(token==0L)DesktopResult.STALE else calls.abort(token,reason)
    }

    override fun seal() {
        val token=handle.load()
        if(token==0L)return
        DesktopResult.fault(calls.seal(token))?.let{localFault.compareAndSet(null,it)}
    }
    override fun abort() {
        val token=handle.load()
        if(token==0L)return
        DesktopResult.fault(calls.abort(token,DesktopResult.ABORTED))?.let{localFault.compareAndSet(null,it)}
    }

    private fun invalidProtocol():Nothing {
        localFault.compareAndSet(null,CaptureFault.InvalidPcm)
        val token=handle.load()
        if(token!=0L)calls.abort(token,DesktopResult.INVALID_PCM)
        throw CaptureException(CaptureFault.InvalidPcm)
    }
    override fun readInto(destination:FloatArray):Int {
        require(destination.size in 1..4096)
        if(!reading.compareAndSet(false,true))invalidProtocol()
        try {
            val token=handle.load()
            if(token==0L)return 0
            val result=calls.read(token,destination,metadata)
            if(result!=DesktopResult.OK) {
                DesktopResult.fault(result)?.let{localFault.compareAndSet(null,it)}
                if(metadata[0]!=0L || metadata[1]!=0L)invalidProtocol()
                return 0
            }
            val first=metadata[0];val count=metadata[1]
            if(first!=nextRead || count !in 1L..destination.size.toLong() ||
                first>Long.MAX_VALUE-count)invalidProtocol()
            nextRead+=count
            return count.toInt()
        }finally{reading.store(false)}
    }
    override suspend fun closeInput(normalDrain:Boolean) {
        val token=handle.exchange(0L)
        if(token==0L)return
        val receipt=IntArray(1)
        val result=calls.close(token,receipt)
        val terminal=DesktopResult.fault(receipt[0]) ?: if(normalDrain && receipt[0]!=DesktopResult.DRAINED)
            CaptureFault.ClosedBeforeEof else null
        terminal?.let{localFault.compareAndSet(null,it)}
        if(result!=DesktopResult.OK && result!=DesktopResult.STALE)
            throw CaptureException(DesktopResult.fault(result)?:CaptureFault.BackendFailure)
    }
}

/** Legacy synthetic test name, not a separate ring implementation. */
internal typealias DesktopFakeInput = DesktopRingInput
