import io.github.ictimon.tinyasr.*
import io.github.ictimon.tinyasr.audio.*
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.last
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.file.Files
import java.nio.file.Path

/** Ordinary public factory consumer, no test-only/friend source or raw JNI.
 * Uses only host-supplied simulated state. Never arm and consume a grant. */
fun main() = runBlocking {
    val access = MacMicrophoneAccess()
    val host = createMacMicrophoneHost(access)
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
    val pending = MacMicrophoneAccess()
    val pendingHost = createMacMicrophoneHost(pending)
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

    // Independent real core artifact can still recognize explicitly supplied
    // existing public PCM, without any microphone grant or hardware call.
    val root = Path.of(checkNotNull(System.getenv("TINYASR_PUBLIC_FIXTURES")))
    val models = root.resolve("models-粵語🙂")
    val pcm = ByteBuffer.wrap(Files.readAllBytes(root.resolve("pcm/en.f32le")))
        .order(ByteOrder.LITTLE_ENDIAN).asFloatBuffer()
    val samples = FloatArray(pcm.remaining()).also { pcm.get(it) }
    withTinyAsr(TinyAsrConfig(listOf(
        ModelAsset("asr", models.resolve("en-es-it-pt.tzf").toString()),
        ModelAsset("vad", models.resolve("silero_vad.onnx").toString()),
    ))) { asr ->
        val final = asr.recognize(PcmSource.fromSamples(samples), Language.English).last()
        check(final.completion == Completion.SPEECH && final.confirmed.isNotEmpty())
    }
    println("PASS source-free public Mac audio factory denial/unarmed/focus gates and core PCM; no device")
}
