package top.aporia.tinyasr.audio

/** Explicit foreground Linux PulseAudio authorization attempt. Only host
 * supplied observations; never queries permissions, opens devices, or
 * automatically starts/retries. New actions need a new scoped attempt. */
class LinuxMicrophoneAccess {
    private val access=ForegroundAccessController()
    fun foreground(active:Boolean)=access.foreground(active)
    fun beginPermissionCheck():Boolean=access.beginPermissionCheck()
    fun permissionResult(observed:PermissionObservation):Boolean=access.permissionResult(observed)
    fun explicitStart():Boolean=access.explicitStart()
    fun cancel()=access.cancel()
    fun revoke()=access.revoke()
    fun muted()=access.muted()
    fun deviceLost()=access.deviceLost()
    fun interrupted()=access.interrupted()
    internal fun backend():CaptureBackend {
        if(System.getProperty("os.name")!="Linux" || System.getProperty("os.arch") !in setOf("amd64","x86_64","aarch64","arm64"))
            return object:CaptureBackend {
                override val capabilities=CaptureCapabilities(CaptureSupport.Unsupported,null)
                override suspend fun inspect()=AccessSnapshot(PermissionObservation.NotApplicable)
                override suspend fun prepare(request:MicrophoneRequest)=
                    Preparation.Rejected(CaptureFault.Unsupported,AccessSnapshot(PermissionObservation.NotApplicable))
            }
        // Existing desktop control protocol, same session ownership. The
        // platform leaf binds PulseAudio, never the Mac hardware driver.
        return MacCaptureBackend(access.host,PackagedMacCalls,beforeDriverCall=access::admit)
    }
}
fun createLinuxMicrophoneHost(access:LinuxMicrophoneAccess):MicrophoneHost=MicrophoneHost(access.backend())
