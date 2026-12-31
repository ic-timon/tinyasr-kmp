package io.github.ictimon.tinyasr.audio

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.StateFlow

// Shared host-supplied state and admission only; no platform permission API.
internal class ForegroundAccessController {
    private val gate = ForegroundAdmissionGate()
    private val permission = MacForegroundPermission()
    fun foreground(active: Boolean) = gate.locked { permission.focus(active) }
    fun beginPermissionCheck(): Boolean = gate.locked { permission.beginPermission() }
    fun permissionResult(observed: PermissionObservation): Boolean =
        gate.locked { permission.permissionResult(observed) }
    fun explicitStart(): Boolean = gate.locked { permission.explicitStart() }
    fun cancel() = gate.locked { permission.cancel() }
    fun revoke() = gate.locked { permission.revoke() }
    fun muted() = gate.locked { permission.terminate(CaptureFault.PrivacyMuted) }
    fun deviceLost() = gate.locked { permission.terminate(CaptureFault.DeviceLost) }
    fun interrupted() = gate.locked { permission.terminate(CaptureFault.Interrupted) }
    fun configurationLost() = gate.locked { permission.terminate(CaptureFault.HostConfiguration) }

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
internal expect class ForegroundAdmissionGate() {
    fun <T> locked(block: () -> T): T
}
