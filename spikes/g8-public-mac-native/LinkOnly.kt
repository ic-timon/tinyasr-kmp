@file:OptIn(kotlinx.cinterop.ExperimentalForeignApi::class)

import io.github.ictimon.tinyasr.audio.capi.tc_version
import io.github.ictimon.tinyasr.audio.capi.tc_mac_status

/** Separate internal C ABI check on the ordinary packaged cinterop
 * dependency; zero token cannot initialize or inspect a device. */
fun main() {
    check(tc_version().toInt() == 1)
    check(tc_mac_status(0uL).toInt() == 11)
    println("PASS packaged Native audio C ABI1/stale-token-only; no device")
}
