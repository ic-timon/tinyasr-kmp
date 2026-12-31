@file:OptIn(kotlinx.cinterop.ExperimentalForeignApi::class)
import top.aporia.tinyasr.internal.capi.tinyasr_version
fun main() { check(tinyasr_version() == 10u) }
