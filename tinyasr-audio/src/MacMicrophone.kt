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
    private val gate = MacAdmissionGate()
    private val permission = MacForegroundPermission()
    fun foreground(active: Boolean) = gate.locked { permission.focus(active) }
    fun beginPermissionCheck(): Boolean = gate.locked { permission.beginPermission() }
    fun permissionResult(observed: PermissionObservation): Boolean =
        gate.locked { permission.permissionResult(observed) }
    fun explicitStart(): Boolean = gate.locked { permission.explicitStart() }
    fun cancel() = gate.locked { permission.cancel() }
    fun revoke() = gate.locked { permission.revoke() }

    internal val host: MacHostAccess = object : MacHostAccess {
        override val snapshot: StateFlow<MacAccess> get() = permission.snapshot
        override suspend fun requestForUserAction(): MacAccess =
            gate.locked { permission.consume() }
    }

    /** Linearizes before admitting each driver call. Never hold a host
     * gate across a potentially blocking driver operation. Cancellation
     * after actual admission settles the returned token, not a hard OS
     * interruption promise. No OS observation happens here. */
    internal fun admit(job: Job): Unit = gate.locked {
        job.ensureActive()
        permission.snapshot.value.fault()?.let { fault ->
            if (fault == CaptureFault.Cancelled) throw CancellationException("explicit host cancel")
            throw CaptureException(fault)
        }
    }
}

/** Short synchronous host-state gate; never held during driver I/O. */
internal expect class MacAdmissionGate() {
    fun <T> locked(block: () -> T): T
}
internal expect fun platformMacCaptureBackend(access: MacMicrophoneAccess): CaptureBackend

/** Creates the optional foreground capture host. On unsupported JVM
 * hosts it reports Unsupported, never attempts native resource loading.
 * No driver admission until the explicit host-owned authorization. */
fun createMacMicrophoneHost(access: MacMicrophoneAccess): MicrophoneHost =
    MicrophoneHost(platformMacCaptureBackend(access))
