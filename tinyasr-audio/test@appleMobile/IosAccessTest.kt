package io.github.ictimon.tinyasr.audio

import kotlinx.coroutines.test.runTest
import kotlin.test.*

class IosAccessTest {
    @Test fun revokeBetweenTapAndEngineAdmission()=runTest {
        val access=IosMicrophoneAccess()
        access.foreground(true)
        assertTrue(access.beginPermissionCheck())
        assertTrue(access.permissionResult(PermissionObservation.Granted))
        access.sessionReady(true)
        assertTrue(access.explicitStart())
        var installed=0
        var starts=0
        var stops=0
        var closes=0
        val backend=IosCaptureBackend(access,open={admit->
            admit()
            object:IosTapDriver {
                override val format=NativeAudioFormat(16000,1)
                override fun start(ingress:IosTapIngress,admit:()->Unit){
                    admit();installed++
                    access.revoke()
                    admit();starts++
                }
                override fun stop(){stops++}
                override fun close(){closes++}
            }
        })
        val failure=assertFailsWith<CaptureException>{backend.prepare(MicrophoneRequest())}
        assertEquals(CaptureFault.PermissionRevoked,failure.fault)
        assertEquals(listOf(1,0,1,1),listOf(installed,starts,stops,closes))
    }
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
