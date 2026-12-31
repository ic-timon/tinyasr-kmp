package io.github.ictimon.tinyasr.audio

// Normal core/data-plane build does not acquire or compile miniaudio.
// The explicit macOS Native audio packaging graph replaces this actual
// with the production linked hardware adapter.
internal actual fun platformMacCaptureBackend(access: MacMicrophoneAccess): CaptureBackend =
    object : CaptureBackend {
        override val capabilities = CaptureCapabilities(CaptureSupport.Unsupported, null)
        override suspend fun inspect() = AccessSnapshot(PermissionObservation.NotApplicable)
        override suspend fun prepare(request: MicrophoneRequest): Preparation =
            Preparation.Rejected(CaptureFault.Unsupported, AccessSnapshot(PermissionObservation.NotApplicable))
    }
