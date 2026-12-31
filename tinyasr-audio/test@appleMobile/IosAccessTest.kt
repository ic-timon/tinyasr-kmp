package tinyasr.audio

import kotlinx.coroutines.test.runTest
import kotlin.test.*

class IosAccessTest {
    @Test fun firstGrantNeedsReadyAndFreshStart()=runTest {
        val access=IosMicrophoneAccess()
        access.foreground(true)
        assertTrue(access.beginPermissionCheck())
        assertTrue(access.permissionResult(PermissionObservation.Granted))
        assertFalse(access.explicitStart())
        access.sessionReady(true)
        assertTrue(access.explicitStart())
        access.interrupted()
        var calls=0
        val backend=IosCaptureBackend(access,open={calls++;error("no device")})
        val result=backend.prepare(MicrophoneRequest())
        assertIs<Preparation.Rejected>(result)
        assertEquals(CaptureFault.Interrupted,result.reason)
        assertEquals(0,calls)
    }
}
