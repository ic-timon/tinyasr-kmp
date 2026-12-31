package io.github.ictimon.tinyasr.internal.jni

import io.github.ictimon.tinyasr.internal.transport.TransportFailure
import io.github.ictimon.tinyasr.internal.transport.TransportFailureKind
import kotlin.test.*

class AndroidRuntimeTest {
    @Test fun gateRequiresApi23And64BitSupportedAbi() {
        checkAndroidRuntime(23, true, listOf("arm64-v8a"))
        checkAndroidRuntime(36, true, listOf("x86_64"))
        for ((sdk, bitness, abis) in listOf(
            Triple(22, true, listOf("arm64-v8a")),
            Triple(36, false, listOf("arm64-v8a")),
            Triple(36, true, listOf("armeabi-v7a", "x86")),
            Triple(36, true, emptyList()),
            Triple(36, true, listOf("riscv64")),
        )) {
            assertEquals(TransportFailureKind.UNSUPPORTED, assertFailsWith<TransportFailure> {
                checkAndroidRuntime(sdk, bitness, abis)
            }.kind)
        }
    }
    @Test fun oneAdmissionAndStickyFailuresWithoutNativeExecution() {
        val ok = AndroidAdmission()
        val loads = java.util.concurrent.atomic.AtomicInteger()
        val pool = java.util.concurrent.Executors.newFixedThreadPool(4)
        try {
            pool.invokeAll(List(12) {
                java.util.concurrent.Callable { ok.ensureLoaded({}, { loads.incrementAndGet() }, { 10 }) }
            }).forEach { it.get() }
        } finally { pool.shutdownNow() }
        assertEquals(1, loads.get())

        for (mode in listOf("platform", "link", "abi", "fatal")) {
            val state = AndroidAdmission()
            var invocations = 0
            val run = {
                state.ensureLoaded(
                    { if (mode == "platform") checkAndroidRuntime(22, true, listOf("arm64-v8a")) },
                    { invocations++; if (mode == "link") throw UnsatisfiedLinkError(); if (mode == "fatal") throw AssertionError("test sentinel") },
                    { 11 },
                )
            }
            if (mode == "fatal") assertFailsWith<AssertionError> { run() }
            else assertEquals(TransportFailureKind.UNSUPPORTED, assertFailsWith<TransportFailure> { run() }.kind)
            assertEquals(TransportFailureKind.UNSUPPORTED, assertFailsWith<TransportFailure> { run() }.kind)
            assertEquals(if (mode == "platform") 0 else 1, invocations)
        }
    }
}
