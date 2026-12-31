package io.github.ictimon.tinyasr

internal actual fun openLocalModel(roles: LocalRoles): PlatformModel =
    throw AsrException.Unsupported("public local-model facade not implemented on this target")
