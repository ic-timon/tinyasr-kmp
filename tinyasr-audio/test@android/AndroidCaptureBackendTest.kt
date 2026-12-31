package io.github.ictimon.tinyasr.audio

import kotlinx.coroutines.*
import kotlinx.coroutines.flow.collect
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import kotlin.test.*

/** Deterministic in-memory driver; never constructs AudioRecord or calls
 * an Android permission, device or service API. */
class AndroidCaptureBackendTest {
    private fun authorized(): AndroidMicrophoneAccess = AndroidMicrophoneAccess().also {
        it.foreground(true)
        check(it.beginPermissionCheck())
        check(it.permissionResult(PermissionObservation.Granted))
        check(it.explicitStart())
    }
    private open class Recorder : AndroidRecorder {
        val starts = AtomicInteger()
        val stops = AtomicInteger()
        val releases = AtomicInteger()
        override fun start() { starts.incrementAndGet() }
        override fun read(destination: ShortArray): Int = 0
        override fun observedFault(): CaptureFault? = null
        override fun stop() { stops.incrementAndGet() }
        override fun release() { releases.incrementAndGet() }
    }

    @Test fun denialAndFirstPermissionDialogNeverOpen() = runBlocking {
        val access = AndroidMicrophoneAccess()
        val opens = AtomicInteger()
        val host = MicrophoneHost(AndroidCaptureBackend(access, { opens.incrementAndGet(); error("no open") }))
        access.foreground(true)
        assertTrue(access.beginPermissionCheck())
        access.foreground(false)
        assertTrue(access.permissionResult(PermissionObservation.Granted))
        assertFalse(access.explicitStart())
        host.withAuthorization {
            assertEquals(CaptureFault.HostInactive, assertIs<AuthorizationResult.Rejected>(it).reason)
        }
        access.foreground(true)
        host.withAuthorization {
            assertEquals(CaptureFault.ScopeExpired, assertIs<AuthorizationResult.Rejected>(it).reason)
        }
        access.revoke()
        assertFalse(access.explicitStart())
        host.withAuthorization {
            assertEquals(CaptureFault.PermissionRevoked, assertIs<AuthorizationResult.Rejected>(it).reason)
        }
        assertEquals(0, opens.get())
    }

    @Test fun stopSettlesDriverAndDrainsAlreadyAdmittedReadOnce() = runBlocking {
        val access = authorized()
        val entered = CompletableDeferred<Unit>()
        val releaseRead = CountDownLatch(1)
        val reads = AtomicInteger()
        val recorder = object : Recorder() {
            override fun read(destination: ShortArray): Int {
                return when (reads.incrementAndGet()) {
                    1 -> { destination[0] = Short.MIN_VALUE; destination[1] = 0; destination[2] = Short.MAX_VALUE; 3 }
                    2 -> {
                        entered.complete(Unit)
                        check(releaseRead.await(5, TimeUnit.SECONDS))
                        destination[0] = -16384; destination[1] = 16384; 2
                    }
                    else -> error("read after stop")
                }
            }
        }
        try {
            withTimeout(10000) {
                MicrophoneHost(AndroidCaptureBackend(access, { recorder })).withMicrophone { mic ->
                    entered.await()
                    val stopping = launch(start = CoroutineStart.UNDISPATCHED) { mic.stop() }
                    // stop admission is synchronous before the settlement wait;
                    // the already admitted fake read may complete now.
                    releaseRead.countDown()
                    stopping.join()
                    val samples = mutableListOf<Float>()
                    mic.chunks.collect { chunk -> chunk.copySamples().forEach(samples::add) }
                    assertEquals(listOf(-1f, 0f, 32767f / 32768f, -.5f, .5f), samples)
                    assertEquals(CaptureOutcome.Delivered(5), mic.state.value.outcome)
                    assertEquals(CaptureRelease.Released, mic.state.value.release)
                }
            }
        } finally { releaseRead.countDown() }
        assertEquals(2, reads.get())
        assertEquals(1, recorder.starts.get())
        assertEquals(1, recorder.stops.get())
        assertEquals(1, recorder.releases.get())
    }

    @Test fun cancellationDuringOpenClosesLateRecorderWithoutStart() = runBlocking {
        val access = authorized()
        val entered = CompletableDeferred<Unit>()
        val releaseOpen = CountDownLatch(1)
        val recorder = Recorder()
        supervisorScope {
            val operation = async {
                MicrophoneHost(AndroidCaptureBackend(access, {
                    entered.complete(Unit)
                    check(releaseOpen.await(5, TimeUnit.SECONDS))
                    recorder
                })).withMicrophone { error("late start") }
            }
            try {
                withTimeout(5000) { entered.await() }
                operation.cancel()
            } finally { releaseOpen.countDown() }
            assertFailsWith<CancellationException> { withTimeout(10000) { operation.await() } }
        }
        assertEquals(0, recorder.starts.get())
        assertEquals(0, recorder.stops.get())
        assertEquals(1, recorder.releases.get())
    }

    @Test fun hostMuteRacingReadDiscardsPcmAndReleases() = runBlocking {
        val access = authorized()
        val entered = CompletableDeferred<Unit>()
        val releaseRead = CountDownLatch(1)
        val recorder = object : Recorder() {
            override fun read(destination: ShortArray): Int {
                entered.complete(Unit)
                check(releaseRead.await(5, TimeUnit.SECONDS))
                destination[0] = 123
                return 1
            }
        }
        var mic: Microphone? = null
        var delivered = false
        try {
            assertEquals(CaptureFault.PrivacyMuted, assertFailsWith<CaptureException> {
                withTimeout(10000) {
                    MicrophoneHost(AndroidCaptureBackend(access, { recorder })).withMicrophone { capture ->
                        mic = capture
                        entered.await()
                        access.privacyMuted()
                        releaseRead.countDown()
                        capture.chunks.collect { delivered = true }
                    }
                }
            }.fault)
        } finally { releaseRead.countDown() }
        assertFalse(delivered)
        assertEquals(CaptureOutcome.Aborted(CaptureFault.PrivacyMuted), mic!!.state.value.outcome)
        assertEquals(CaptureRelease.Released, mic!!.state.value.release)
        assertEquals(1, recorder.stops.get())
        assertEquals(1, recorder.releases.get())
    }
}
