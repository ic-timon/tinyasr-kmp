@file:OptIn(kotlin.concurrent.atomics.ExperimentalAtomicApi::class)
package io.github.ictimon.tinyasr.audio

import kotlinx.coroutines.Job
import kotlinx.coroutines.ensureActive
import kotlin.concurrent.atomics.AtomicBoolean
import platform.Foundation.NSLock

internal actual class ForegroundAdmissionGate actual constructor() {
    private val gate = NSLock()
    actual fun <T> locked(block: () -> T): T {
        gate.lock()
        try { return block() } finally { gate.unlock() }
    }
}

/** One foreground attempt. The application owns actual permission and
 * AVAudioSession category, mode and activation; this is a cached host gate,
 * not a system permission/session query. Never auto-restart after a fault. */
class IosMicrophoneAccess {
    private val access = ForegroundAccessController()
    private val ready = AtomicBoolean(false)
    fun foreground(active: Boolean) = access.foreground(active)
    fun beginPermissionCheck(): Boolean = access.beginPermissionCheck()
    fun permissionResult(observed: PermissionObservation): Boolean = access.permissionResult(observed)
    /** Host confirms its session is already configured and active, and
     * forwards loss/deactivation. SDK never changes that shared session. */
    fun sessionReady(active: Boolean) {
        if (ready.exchange(active) && !active) access.configurationLost()
    }
    fun explicitStart(): Boolean = ready.load() && access.explicitStart()
    fun cancel() = access.cancel()
    fun revoke() = access.revoke()
    fun routeChanged() = access.deviceLost()
    fun interrupted() = access.interrupted()
    fun privacyMuted() = access.muted()
    internal val host get() = access.host
    internal fun fault(): CaptureFault? = host.captureFault() ?: if (!ready.load()) CaptureFault.HostConfiguration else null
    internal fun admit(job: Job) {
        job.ensureActive()
        access.admit(job)
        if (!ready.load()) throw CaptureException(CaptureFault.HostConfiguration)
    }
}

/** Inert. No AVAudioEngine/input node/permission operation until an explicit
 * foreground, permission-granted, session-ready fresh Start is consumed. */
fun createIosMicrophoneHost(access: IosMicrophoneAccess): MicrophoneHost =
    MicrophoneHost(IosCaptureBackend(access, ::openIosTapDriver))
