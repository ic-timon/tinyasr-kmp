package io.github.ictimon.tinyasr.audio

internal actual class ForegroundAdmissionGate actual constructor() {
    private val gate = Any()
    actual fun <T> locked(block: () -> T): T = synchronized(gate, block)
}
internal actual fun platformMacCaptureBackend(access: MacMicrophoneAccess): CaptureBackend {
    val os = System.getProperty("os.name", "")
    val arch = System.getProperty("os.arch", "")
    if (os != "Mac OS X" || arch !in setOf("aarch64", "arm64"))
        return object : CaptureBackend {
            override val capabilities = CaptureCapabilities(CaptureSupport.Unsupported, null)
            override suspend fun inspect() = AccessSnapshot(PermissionObservation.NotApplicable)
            override suspend fun prepare(request: MicrophoneRequest): Preparation =
                Preparation.Rejected(CaptureFault.Unsupported, AccessSnapshot(PermissionObservation.NotApplicable))
        }
    return MacCaptureBackend(access.host, PackagedMacCalls, beforeDriverCall = access::admit)
}
