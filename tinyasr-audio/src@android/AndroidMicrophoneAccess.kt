package io.github.ictimon.tinyasr.audio

import kotlinx.coroutines.Job

internal actual class ForegroundAdmissionGate actual constructor() {
    private val gate = Any()
    actual fun <T> locked(block: () -> T): T = synchronized(gate, block)
}

/**
 * One explicit foreground Android recording attempt. The Activity/host
 * owns runtime permission requests/results, foreground/lifecycle, and
 * any system privacy observation. No SDK permission query or request.
 */
class AndroidMicrophoneAccess {
    private val access = ForegroundAccessController()
    fun foreground(active: Boolean) = access.foreground(active)
    fun beginPermissionCheck(): Boolean = access.beginPermissionCheck()
    fun permissionResult(observed: PermissionObservation): Boolean = access.permissionResult(observed)
    fun explicitStart(): Boolean = access.explicitStart()
    fun cancel() = access.cancel()
    fun revoke() = access.revoke()
    fun privacyMuted() = access.muted()
    fun deviceLost() = access.deviceLost()
    fun interrupted() = access.interrupted()

    internal val host: MacHostAccess get() = access.host
    internal fun admit(job: Job): Unit = access.admit(job)
}

/** An inert factory. Only an explicitly armed authorization can open or
 * start AudioRecord; no permission/UI/service or storage action here. */
fun createAndroidMicrophoneHost(access: AndroidMicrophoneAccess): MicrophoneHost =
    MicrophoneHost(AndroidCaptureBackend(access, ::openAndroidRecorder))
