package top.aporia.tinyasr.bootstrap

// Internal toolchain smoke only. G1 defines the actual SDK contract.
internal expect fun bootstrapTarget(): String

internal fun bootstrapIdentity(): String = "tinyasr-kmp:" + bootstrapTarget()
