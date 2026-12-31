package io.github.ictimon.tinyasr.audio

import kotlinx.coroutines.*
import kotlinx.coroutines.flow.*
import kotlin.concurrent.atomics.AtomicBoolean
import kotlin.concurrent.atomics.AtomicLong
import kotlin.concurrent.atomics.ExperimentalAtomicApi
import io.github.ictimon.tinyasr.PcmChunk

/**
 * Actual in-memory data plane for the accepted CaptureBackendSession seam.
 * No hardware port. A later authorized platform adapter must physically halt
 * its producer at stop and release its own resources at close; this session
 * seals callback admission immediately and owns only its ring/worker monitor.
 *
 * No channel send, event allocation or coroutine launch in callback offer().
 * An explicit structured host scope polls sticky ring faults independently of
 * reader progress (including a slow/suspended downstream). Polling is a
 * configured common fallback, not a wall-clock scheduling guarantee;
 * actual native/JS wakeup policy is a later
 * backend decision, never a realtime-safety claim from synthetic tests.
 */
@OptIn(ExperimentalAtomicApi::class)
internal class BufferedCaptureSession(
    val input: MonoCaptureInput,
    scope: CoroutineScope,
    private val chunkFrames: Int = 320,
    private val readFrames: Int = 480,
    private val pollMillis: Long = 2,
    private val postReleaseFault: () -> CaptureFault? = { null },
) : CaptureBackendSession {
    init {
        require(chunkFrames in 1..1600 && readFrames in 1..4096 && pollMillis in 1..20)
        scope.coroutineContext.ensureActive()
    }
    private val closed = AtomicBoolean(false)
    private val collecting = AtomicBoolean(false)
    private val normalDrain = AtomicBoolean(false)
    private val releaseSettled = CompletableDeferred<Result<Unit>>()
    private val clipped = AtomicLong(0)
    private val mutableFault = MutableStateFlow<CaptureFault?>(null)
    override val faults: StateFlow<CaptureFault?> = mutableFault.asStateFlow()
    val saturatedFrames: Long get() = clipped.load()

    /** Only cached host/terminal faults; no calls into native ownership. */
    fun noteExternalFault(fault:CaptureFault):CaptureFault {
        mutableFault.compareAndSet(null,fault)
        return checkNotNull(mutableFault.value)
    }

    private fun publishFault() {
        input.fault?.let(::noteExternalFault)
    }

    private val monitor = scope.launch {
        while (isActive && !closed.load()) {
            publishFault()
            if (faults.value != null) break
            delay(pollMillis)
        }
    }

    private fun checkInput() {
        publishFault()
        faults.value?.let { throw CaptureException(it) }
        if (closed.load() || input.isAborted) throw CaptureException(CaptureFault.ClosedBeforeEof)
    }

    override val chunks: Flow<PcmChunk> = flow {
        if (!collecting.compareAndSet(false, true)) throw CaptureException(CaptureFault.AlreadyConsumed)
        val resampler = RationalResampler(input.format.rate)
        val readBuffer = FloatArray(readFrames)
        val output = FloatArray(chunkFrames)
        var filled = 0
        var first = 0L
        suspend fun flush() {
            checkInput()
            currentCoroutineContext().ensureActive()
            if (filled == 0) return
            val samples = if (filled == output.size) output else output.copyOf(filled)
            val chunk = PcmChunk.copyOf(first, samples)
            first += filled
            filled = 0
            emit(chunk)
        }
        suspend fun append() {
            output[filled++] = resampler.output
            if (filled == output.size) flush()
        }
        try {
            while (true) {
                checkInput()
                currentCoroutineContext().ensureActive()
                val count = input.readInto(readBuffer)
                checkInput()
                for (i in 0 until count) {
                    if (resampler.push(readBuffer[i])) append()
                }
                if (count == 0) {
                    if (input.drained()) break
                    delay(pollMillis)
                }
            }
            while (resampler.finishNext()) append()
            flush()
            checkInput()
            currentCoroutineContext().ensureActive()
            check(first == RationalResampler.expectedFrames(resampler.inputFrames, input.format.rate))
            normalDrain.store(true)
        } catch (failure: Throwable) {
            input.abort()
            throw failure
        } finally {
            clipped.store(resampler.saturatedFrames)
        }
    }

    override suspend fun stopProducer() { input.seal() }

    override suspend fun close() {
        withContext(NonCancellable) {
            if (closed.compareAndSet(false, true)) {
                var primary: Throwable? = null
                suspend fun settle(action: suspend () -> Unit) {
                    try { action() }
                    catch (failure: Throwable) {
                        if (primary == null) primary = failure
                        else if (primary !== failure) primary!!.addSuppressed(failure)
                    }
                }
                settle { if (!normalDrain.load()) input.abort(); publishFault() }
                settle { monitor.cancelAndJoin() }
                settle { input.closeInput(normalDrain.load()) }
                // A native close receipt can reveal a fault that won after
                // worker EOF but before physical release settled.
                settle { publishFault() }
                // External host latch may change while physical release is
                // pending; record it after native receipt and before settlement.
                settle { postReleaseFault()?.let(::noteExternalFault) }
                releaseSettled.complete(primary?.let { Result.failure(it) } ?: Result.success(Unit))
            }
            releaseSettled.await().getOrThrow()
        }
    }
}
