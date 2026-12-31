package io.github.ictimon.tinyasr.audio

import platform.Foundation.NSLock

internal actual class ForegroundAdmissionGate actual constructor() {
    private val gate = NSLock()
    actual fun <T> locked(block: () -> T): T {
        gate.lock()
        try { return block() } finally { gate.unlock() }
    }
}
