package io.github.ictimon.tinyasr

import io.github.ictimon.tinyasr.internal.jni.AndroidTransport

internal actual fun openLocalModel(roles: LocalRoles): PlatformModel {
    // Only host-authorized absolute regular files; no URI resolution,
    // permission request, or implicit model fetch inside the SDK.
    listOfNotNull(roles.asr, roles.vad, roles.paragraph, roles.lid).forEach(::checkAndroidModelFile)
    val lid = localLidPack(roles)
    val model = AndroidTransport.open(roles.asr, roles.vad, roles.paragraph, lid?.model, lid?.vad)
    return PlatformModel(model, { model.close() }, lid?.classes.orEmpty())
}
