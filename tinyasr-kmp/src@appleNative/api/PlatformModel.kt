@file:OptIn(kotlinx.cinterop.ExperimentalForeignApi::class)

package io.github.ictimon.tinyasr

import kotlinx.cinterop.*
import platform.posix.*
import io.github.ictimon.tinyasr.internal.nativebridge.NativeTransport

internal actual fun openLocalModel(roles: LocalRoles): PlatformModel {
    val paths = listOfNotNull(roles.asr, roles.vad, roles.paragraph, roles.lid)
    if (paths.any { path ->
        !path.startsWith("/") || memScoped {
            val details = alloc<stat>()
            stat(path, details.ptr) != 0 ||
                (details.st_mode.toInt() and S_IFMT) != S_IFREG ||
                access(path, R_OK) != 0
        }
    }) throw AsrException.ModelUnavailable("absolute readable local model files required")
    val lid = localLidPack(roles)
    val model = NativeTransport.open(roles.asr, roles.vad, roles.paragraph, lid?.model, lid?.vad)
    return PlatformModel(model, { model.close() }, lid?.classes.orEmpty())
}
