package io.github.ictimon.tinyasr.audio

import kotlinx.coroutines.*
import kotlinx.coroutines.flow.buffer
import kotlinx.coroutines.flow.flowOn
import java.util.concurrent.atomic.AtomicReference
import kotlin.time.TimeSource
import kotlin.time.TimeMark
import kotlin.time.Duration.Companion.seconds

private enum class ReaderMode { Running, Stop, Abort }

private fun captureFault(failure: Throwable): CaptureFault = when (failure) {
    is CaptureException -> failure.fault
    is CancellationException -> CaptureFault.Cancelled
    is SecurityException -> CaptureFault.PermissionRevoked
    else -> CaptureFault.BackendFailure
}

/** One structured IO worker owns every driver operation and settlement.
 * No read on a UI/consumer callback, no device recreation. Nonblocking
 * read is bounded; an admitted driver call that blocks may only settle on
 * return. The ring never fabricates data or discards an admitted clean
 * block on normal stop; abort/fault discards the entire pending input. */
@OptIn(ExperimentalCoroutinesApi::class)
internal class AndroidCaptureInput(
    private val access: AndroidMicrophoneAccess,
    scope: CoroutineScope,
    private val open: () -> AndroidRecorder,
) : MonoCaptureInput {
    override val format = NativeAudioFormat(16000, 1)
    private val ring = NativeAudioRing(format, 32768)
    private val mode = AtomicReference(ReaderMode.Running)
    private val sticky = AtomicReference<CaptureFault?>(null)
    private val ready = CompletableDeferred<Result<Unit>>()
    private val settled = CompletableDeferred<Result<Unit>>()

    override val fault: CaptureFault? get() = sticky.get() ?: ring.fault ?: access.host.captureFault()
    override val isAborted: Boolean get() = ring.isAborted
    override fun readInto(destination: FloatArray): Int = if (fault == null) ring.readInto(destination) else 0
    override fun drained(): Boolean = ring.drained()
    // No direct ring sealing by clients: stopAndSeal waits for the sole
    // driver owner to settle before normal EOF.
    override fun seal() { mode.compareAndSet(ReaderMode.Running, ReaderMode.Stop) }
    override fun abort() { mode.set(ReaderMode.Abort); ring.abort() }

    suspend fun awaitReady() = ready.await().getOrThrow()
    suspend fun stopAndSeal() {
        seal()
        settled.await().getOrThrow()
        fault?.let { throw CaptureException(it) }
    }
    override suspend fun closeInput(normalDrain: Boolean) {
        if (!normalDrain) abort()
        settled.await().getOrThrow()
    }

    init {
        // ATOMIC enters finally even when the parent cancels before this
        // dispatched worker begins; no driver admission before ensureActive.
        scope.launch(Dispatchers.IO, start = CoroutineStart.ATOMIC) { runReader() }
    }

    private suspend fun runReader() {
        var recorder: AndroidRecorder? = null
        var attemptedStart = false
        var primary: Throwable? = null
        var cleanup: Throwable? = null
        val job = currentCoroutineContext().job
        fun admit() {
            access.admit(job)
            if (mode.get() != ReaderMode.Running) throw CancellationException("capture admission ended")
        }
        fun fail(reason: CaptureFault) {
            sticky.compareAndSet(null, reason)
            abort()
        }
        try {
            admit()
            val driver = open()
            recorder = driver
            admit()
            attemptedStart = true
            driver.start()
            admit()
            ready.complete(Result.success(Unit))
            val shorts = ShortArray(1024)
            val floats = FloatArray(shorts.size)
            var nextFrame = 0L
            while (mode.get() == ReaderMode.Running) {
                job.ensureActive()
                access.admit(job)
                driver.observedFault()?.let { throw CaptureException(it) }
                // Recheck after an observation that may block. This mode
                // read is the admission point relative to Stop/Abort.
                access.admit(job)
                if (mode.get() != ReaderMode.Running) break
                // An already admitted read may finish during normal Stop.
                val n = driver.read(shorts)
                job.ensureActive()
                if (mode.get() == ReaderMode.Abort) break
                access.admit(job)
                driver.observedFault()?.let { throw CaptureException(it) }
                if (n !in 0..shorts.size) throw CaptureException(CaptureFault.InvalidPcm)
                if (n == 0) {
                    if (mode.get() == ReaderMode.Running) delay(5)
                    continue
                }
                for (i in 0 until n) floats[i] = shorts[i].toFloat() / 32768f
                when (ring.offer(nextFrame, floats, 0, n)) {
                    OfferResult.Accepted -> nextFrame += n
                    OfferResult.Overrun -> throw CaptureException(CaptureFault.Overrun)
                    OfferResult.InvalidPcm -> throw CaptureException(CaptureFault.InvalidPcm)
                    OfferResult.Aborted, OfferResult.Stopped -> break
                }
            }
        } catch (failure: Throwable) {
            val reason = if (failure is SecurityException && !attemptedStart) CaptureFault.PermissionDenied
                         else captureFault(failure)
            primary = if (failure is CaptureException || failure is CancellationException) failure
                      else CaptureException(reason).also { it.addSuppressed(failure) }
            fail(reason)
        } finally {
            withContext(NonCancellable) {
                fun settle(action: () -> Unit) {
                    try { action() } catch (failure: Throwable) {
                        if (cleanup == null) cleanup = failure
                        else if (cleanup !== failure) cleanup!!.addSuppressed(failure)
                    }
                }
                // Even a failed start can partially activate a recorder.
                // Always attempt release independently from stop.
                recorder?.let { driver ->
                    if (attemptedStart) settle { driver.stop() }
                    settle { driver.release() }
                }
                cleanup?.let {
                    if (primary == null) fail(captureFault(it))
                    if (primary !== it) primary?.addSuppressed(it)
                }
                access.host.captureFault()?.let(::fail)
                if (!job.isActive) fail(CaptureFault.Cancelled)
                if (mode.get() == ReaderMode.Stop && fault == null && cleanup == null)
                    ring.seal()
                else abort()
                if (!ready.isCompleted) ready.complete(Result.failure(primary ?: cleanup ?:
                    CaptureException(fault ?: CaptureFault.ClosedBeforeEof)))
                settled.complete(cleanup?.let { Result.failure(it) } ?: Result.success(Unit))
            }
        }
    }
}

internal class AndroidCaptureBackend(
    private val access: AndroidMicrophoneAccess,
    private val open: () -> AndroidRecorder,
    private val clock: TimeSource = TimeSource.Monotonic,
) : CaptureBackend {
    override val capabilities = CaptureCapabilities(CaptureSupport.Available, AuthorizationPath.PrepareStream)
    override suspend fun inspect() = AccessSnapshot(access.host.snapshot.value.permission)
    override suspend fun prepare(request: MicrophoneRequest): Preparation {
        val initial = access.host.requestForUserAction()
        initial.fault()?.let { return Preparation.Rejected(it, AccessSnapshot(initial.permission)) }
        val scope = CoroutineScope(currentCoroutineContext())
        val input = AndroidCaptureInput(access, scope, open)
        try {
            input.awaitReady()
            currentCoroutineContext().ensureActive()
            input.fault?.let { throw CaptureException(it) }
            return Preparation.Prepared(AndroidPrepared(access, scope, input, clock.markNow()))
        } catch (failure: Throwable) {
            withContext(NonCancellable) {
                runCatching { input.closeInput(false) }.exceptionOrNull()
                    ?.let { if (failure !== it) failure.addSuppressed(it) }
            }
            throw failure
        }
    }
}

private class AndroidPrepared(
    private val access: AndroidMicrophoneAccess,
    private val scope: CoroutineScope,
    private val input: AndroidCaptureInput,
    private val since: TimeMark,
) : PreparedCapture {
    private enum class Phase { Prepared, Claiming, Transferred, Settled }
    private val phase = AtomicReference(Phase.Prepared)
    private val watcher = scope.launch {
        delay(1000)
        if (phase.compareAndSet(Phase.Prepared, Phase.Settled)) {
            withContext(NonCancellable) { runCatching { input.closeInput(false) } }
        }
    }

    override suspend fun start(): CaptureBackendSession {
        if (!phase.compareAndSet(Phase.Prepared, Phase.Claiming)) {
            scope.coroutineContext.ensureActive()
            throw CaptureException(input.fault ?: CaptureFault.ScopeExpired)
        }
        try {
            access.admit(scope.coroutineContext.job)
            if (since.elapsedNow() >= 1.seconds) throw CaptureException(CaptureFault.ScopeExpired)
            input.fault?.let { throw CaptureException(it) }
            val backend = BufferedCaptureSession(input, scope, postReleaseFault = { access.host.captureFault() })
            check(phase.compareAndSet(Phase.Claiming, Phase.Transferred))
            watcher.cancel()
            return object : CaptureBackendSession {
                override val chunks = backend.chunks.flowOn(Dispatchers.Default).buffer(0)
                override val faults = backend.faults
                override fun terminalFault(): CaptureFault? =
                    backend.faults.value ?: input.fault?.let(backend::noteExternalFault)
                override suspend fun stopProducer() = input.stopAndSeal()
                override suspend fun close() = backend.close()
            }
        } catch (failure: Throwable) {
            phase.set(Phase.Settled)
            watcher.cancel()
            withContext(NonCancellable) {
                runCatching { input.closeInput(false) }.exceptionOrNull()
                    ?.let { if (failure !== it) failure.addSuppressed(it) }
            }
            throw failure
        }
    }

    override suspend fun abandon() {
        if (phase.compareAndSet(Phase.Prepared, Phase.Settled) || phase.get() == Phase.Settled) {
            watcher.cancelAndJoin()
            input.closeInput(false)
        }
    }
}
