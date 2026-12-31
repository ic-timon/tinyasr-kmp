package tinyasr

import java.nio.file.Files
import java.nio.file.Path
import tinyasr.internal.jni.JvmTransport

internal actual fun openLocalModel(roles: LocalRoles): PlatformModel {
    val paths = listOfNotNull(roles.asr, roles.vad, roles.paragraph)
    if (paths.any { path ->
        try { val p = Path.of(path); !p.isAbsolute || !Files.isRegularFile(p) || !Files.isReadable(p) }
        catch (_: Exception) { true }
    }) throw AsrException.ModelUnavailable("absolute readable local model files required")
    val model = JvmTransport.open(roles.asr, roles.vad, roles.paragraph)
    return PlatformModel(model) { model.close() }
}
