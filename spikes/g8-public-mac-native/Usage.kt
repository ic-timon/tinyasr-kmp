@file:OptIn(kotlinx.cinterop.ExperimentalForeignApi::class)

import io.github.ictimon.tinyasr.*
import io.github.ictimon.tinyasr.audio.*
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.*
import kotlinx.cinterop.*
import platform.posix.*

private fun pcm(path: String): FloatArray = memScoped {
    val file = fopen(path, "rb") ?: error("fixture is not readable")
    try {
        check(fseek(file, 0, SEEK_END) == 0)
        val count = ftell(file)
        check(count > 0 && count <= 64L * 1024 * 1024 && count % 4 == 0L)
        rewind(file)
        val bytes = ByteArray(count.toInt())
        bytes.usePinned { check(fread(it.addressOf(0), 1uL, count.toULong(), file) == count.toULong()) }
        FloatArray(bytes.size / 4) { i ->
            val j = i * 4
            Float.fromBits((bytes[j].toInt() and 255) or ((bytes[j + 1].toInt() and 255) shl 8) or
                ((bytes[j + 2].toInt() and 255) shl 16) or ((bytes[j + 3].toInt() and 255) shl 24))
        }
    } finally { check(fclose(file) == 0) }
}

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

    // Existing authorized public fixture, no recording. The consumer
    // uses only the staged audio coordinate and its transitive core leaf.
    val root = requireNotNull(getenv("TINYASR_PUBLIC_FIXTURES")?.toKString())
    val models = "$root/models-粵語🙂"
    withTinyAsr(TinyAsrConfig(listOf(
        ModelAsset("asr", "$models/en-es-it-pt.tzf"),
        ModelAsset("vad", "$models/silero_vad.onnx"),
    ))) { asr ->
        val final = asr.recognize(PcmSource.fromSamples(pcm("$root/pcm/en.f32le")), Language.English).last()
        check(final.completion == Completion.SPEECH && final.confirmed.isNotEmpty())
    }
    println("PASS source-free Native public Mac audio factory denial/unarmed/focus and core PCM; no device")
}
