package io.github.ictimon.tinyasr.audio

import kotlinx.coroutines.Job

/**
 * One foreground macOS authorization attempt. The app owns all system
 * permission checks/requests and focus observation. This object never
 * consults TCC or opens a device. Marshal permission callbacks to the
 * host event dispatcher; updates and driver admission are serialized here.
 *
 * For an already granted permission, the explicit user action can record
 * the cached grant and arm immediately. For an initially unresolved
 * system dialog, record the result and wait for a fresh explicit Start.
 * Revoke, cancel or actual focus loss after arming is terminal; construct
 * a new attempt only for a new explicit user action, never auto-resume.
 */
class MacMicrophoneAccess {
    private val access = ForegroundAccessController()
    fun foreground(active: Boolean) = access.foreground(active)
    fun beginPermissionCheck(): Boolean = access.beginPermissionCheck()
    fun permissionResult(observed: PermissionObservation): Boolean = access.permissionResult(observed)
    fun explicitStart(): Boolean = access.explicitStart()
    fun cancel() = access.cancel()
    fun revoke() = access.revoke()

    internal val host: MacHostAccess get() = access.host
    internal fun admit(job: Job): Unit = access.admit(job)
}

internal expect fun platformMacCaptureBackend(access: MacMicrophoneAccess): CaptureBackend

/** Creates the optional foreground capture host. On unsupported JVM
 * hosts it reports Unsupported, never attempts native resource loading.
 * No driver admission until the explicit host-owned authorization. */
fun createMacMicrophoneHost(access: MacMicrophoneAccess): MicrophoneHost =
    MicrophoneHost(platformMacCaptureBackend(access))
