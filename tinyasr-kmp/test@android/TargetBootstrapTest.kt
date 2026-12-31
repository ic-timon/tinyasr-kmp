package io.github.ictimon.tinyasr.bootstrap

import kotlin.test.Test
import kotlin.test.assertEquals

class TargetBootstrapTest {
    @Test
    fun selectsExactFragment() {
        assertEquals("tinyasr-kmp:android", bootstrapIdentity())
    }
}
