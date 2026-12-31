package io.github.ictimon.tinyasr.audio

import kotlinx.coroutines.*
import kotlinx.coroutines.test.runTest
import kotlin.test.*

class MacMicrophoneAccessTest {
    @Test fun deniedAndUnarmedActionsNeverReachDriver() = runTest {
        val access = MacMicrophoneAccess()
        access.foreground(true)
        val host = createMacMicrophoneHost(access)
        if (host.capabilities.support == CaptureSupport.Unsupported) {
            assertEquals(PermissionObservation.NotApplicable, host.inspect().permission)
            assertEquals(CaptureFault.Unsupported, assertFailsWith<CaptureException> {
                host.withMicrophone { error("unsupported capture") }
            }.fault)
            return@runTest
        }
        assertEquals(PermissionObservation.Unknown, host.inspect().permission)
        assertEquals(CaptureFault.ScopeExpired, assertFailsWith<CaptureException> {
            host.withMicrophone { error("unarmed capture") }
        }.fault)
        assertTrue(access.beginPermissionCheck())
        access.foreground(false) // normal OS-dialog deactivation; not a capture
        assertFalse(access.permissionResult(PermissionObservation.Denied))
        access.foreground(true)
        assertFalse(access.explicitStart())
        assertEquals(CaptureFault.PermissionDenied, assertFailsWith<CaptureException> {
            host.withMicrophone { error("denied capture") }
        }.fault)
    }

    @Test fun freshExplicitStartAndAdmissionRejectsLatchedLoss() = runTest {
        val access = MacMicrophoneAccess()
        access.foreground(true)
        assertTrue(access.beginPermissionCheck())
        access.foreground(false)
        assertTrue(access.permissionResult(PermissionObservation.Granted))
        assertFalse(access.explicitStart())
        access.foreground(true)
        assertTrue(access.explicitStart())
        assertNull(access.host.requestForUserAction().fault())
        assertEquals(CaptureFault.ScopeExpired, access.host.requestForUserAction().fault())
        val job = Job()
        access.admit(job)
        access.foreground(false)
        access.foreground(true)
        assertEquals(CaptureFault.HostInactive,
            assertFailsWith<CaptureException> { access.admit(job) }.fault)
        assertFalse(access.explicitStart())
    }

    @Test fun cancellationDuringVersionProbeCannotAdmitPrepare() = runTest {
        val access = MacMicrophoneAccess()
        access.foreground(true)
        assertTrue(access.beginPermissionCheck())
        assertTrue(access.permissionResult(PermissionObservation.Granted))
        assertTrue(access.explicitStart())
        val owner = Job()
        var opens = 0
        val fake = object : MacCalls by PackagedMacCalls {
            override fun version(): Int {
                owner.cancel(CancellationException("cancel during inert version probe"))
                return 1
            }
            override fun prepare(format: IntArray): Long {
                opens++
                error("cancelled attempt must not open")
            }
        }
        val capture = CoroutineScope(owner + Dispatchers.Default).async {
            MicrophoneHost(MacCaptureBackend(access.host, fake, beforeDriverCall = access::admit))
                .withMicrophone { error("cancelled attempt must not capture") }
        }
        assertFailsWith<CancellationException> { capture.await() }
        assertEquals(0, opens)
    }
}
