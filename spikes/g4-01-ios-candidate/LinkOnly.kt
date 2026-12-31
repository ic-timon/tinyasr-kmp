@file:OptIn(kotlinx.cinterop.ExperimentalForeignApi::class)
import tinyasr.internal.capi.tinyasr_version
fun main() { check(tinyasr_version() == 10u) }
