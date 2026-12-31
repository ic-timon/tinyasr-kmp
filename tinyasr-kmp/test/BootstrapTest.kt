package io.github.ictimon.tinyasr.bootstrap

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class BootstrapTest {
    @Test
    fun commonCodeReachesTargetActual() {
        val target = bootstrapTarget()
        assertTrue(target in setOf("jvm", "android", "macosArm64", "iosArm64", "iosSimulatorArm64", "wasmJs"))
        assertEquals("tinyasr-kmp:$target", bootstrapIdentity())
    }
}
