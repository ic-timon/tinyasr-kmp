package tinyasr.audio

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.StateFlow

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
    private val gate = Any()
    private val permission = MacForegroundPermission()
    fun foreground(active: Boolean) = synchronized(gate) { permission.focus(active) }
    fun beginPermissionCheck(): Boolean = synchronized(gate) { permission.beginPermission() }
    fun permissionResult(observed: PermissionObservation): Boolean =
        synchronized(gate) { permission.permissionResult(observed) }
    fun explicitStart(): Boolean = synchronized(gate) { permission.explicitStart() }
    fun cancel() = synchronized(gate) { permission.cancel() }
    fun revoke() = synchronized(gate) { permission.revoke() }

    internal val host: MacHostAccess = object : MacHostAccess {
        override val snapshot: StateFlow<MacAccess> get() = permission.snapshot
        override suspend fun requestForUserAction(): MacAccess =
            synchronized(gate) { permission.consume() }
    }

    /** Linearizes before admitting each driver call. Never hold a host
     * gate across a potentially blocking driver operation. Cancellation
     * after actual admission settles the returned token, not a hard OS
     * interruption promise. No OS observation happens here. */
    internal fun admit(job: Job): Unit = synchronized(gate) {
        job.ensureActive()
        permission.snapshot.value.fault()?.let { fault ->
            if (fault == CaptureFault.Cancelled) throw CancellationException("explicit host cancel")
            throw CaptureException(fault)
        }
    }
}

/**
 * Creates an optional foreground capture host on macOS ARM64 JVM. It is
 * inert until the caller supplies an explicitly armed host-owned grant
 * and enters withMicrophone/withAuthorization. No arbitrary native path,
 * automatic permission prompt, recording destination or retry.
 */
fun createMacMicrophoneHost(access: MacMicrophoneAccess): MicrophoneHost {
    val os = System.getProperty("os.name", "")
    val arch = System.getProperty("os.arch", "")
    if (os != "Mac OS X" || arch !in setOf("aarch64", "arm64"))
        return MicrophoneHost(object : CaptureBackend {
            override val capabilities = CaptureCapabilities(CaptureSupport.Unsupported, null)
            override suspend fun inspect() = AccessSnapshot(PermissionObservation.NotApplicable)
            override suspend fun prepare(request: MicrophoneRequest): Preparation =
                Preparation.Rejected(CaptureFault.Unsupported, AccessSnapshot(PermissionObservation.NotApplicable))
        })
    return MicrophoneHost(MacCaptureBackend(access.host, PackagedMacCalls, beforeDriverCall = access::admit))
}
