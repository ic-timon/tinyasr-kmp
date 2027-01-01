import top.aporia.tinyasr.*
import top.aporia.tinyasr.audio.*
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.last
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.file.Files
import java.nio.file.Path

/** Ordinary public factory consumer, no test-only/friend source or raw JNI.
 * Uses only host-supplied simulated state. Never arm and consume a grant. */
fun main() = runBlocking {
    val access = LinuxMicrophoneAccess()
    val host = createLinuxMicrophoneHost(access)
    access.foreground(true)
    check(host.inspect().permission == PermissionObservation.Unknown)
    check(runCatching { host.withMicrophone { error("unarmed") } }
        .exceptionOrNull().let { it is CaptureException && it.fault == CaptureFault.ScopeExpired })
    check(access.beginPermissionCheck())
    access.foreground(false) // simulated permission dialog focus transition
    check(!access.permissionResult(PermissionObservation.Denied))
    access.foreground(true)
    check(!access.explicitStart())
    host.withAuthorization {
        check(it is AuthorizationResult.Rejected && it.reason == CaptureFault.PermissionDenied)
    }
    val pending = LinuxMicrophoneAccess()
    val pendingHost = createLinuxMicrophoneHost(pending)
    pending.foreground(true)
    check(pending.beginPermissionCheck())
    pending.foreground(false)
    check(pending.permissionResult(PermissionObservation.Granted))
    check(!pending.explicitStart()) // dialog is not a foreground Start
    pending.foreground(true)
    check(pending.explicitStart())
    pending.foreground(false) // actual loss simulated BEFORE consuming grant
    pending.foreground(true)
    pendingHost.withAuthorization {
        check(it is AuthorizationResult.Rejected && it.reason == CaptureFault.HostInactive)
    }

    println("PASS source-free Linux PulseAudio public gates; no device")
    linkOnly()
}

/** Deliberate internal model-free loader probe, not public API use. Invokes
 * only version and stale token status; neither can initialize CoreAudio.
 * Never call prepare/start or any OS permission/device query. */
fun linkOnly() {
    val runtime = Class.forName("top.aporia.tinyasr.audio.AudioJvmRuntime")
    val owner = runtime.getField("INSTANCE").get(null)
    runtime.getMethod("ensureLoaded").invoke(owner)
    runtime.getMethod("ensureLoaded").invoke(owner)
    val bindings = Class.forName("top.aporia.tinyasr.audio.MacJniBindings")
    val receiver = bindings.getField("INSTANCE").get(null)
    check(bindings.getMethod("version").invoke(receiver) == 1)
    check(bindings.getMethod("status", Long::class.javaPrimitiveType).invoke(receiver, 0L) == 11)
    println("PASS packaged same-codeSource audio JNI ABI1 and stale token; no device")
}
