package top.aporia.tinyasr.bootstrap

import kotlinx.cinterop.ExperimentalForeignApi
import kotlin.test.Test
import kotlin.test.assertEquals
import top.aporia.tinyasr.internal.capi.tinyasr_version

/** Model-free link proof of the actual registered static archive, not ASR. */
@OptIn(ExperimentalForeignApi::class)
class NativeBuildTest {
    @Test fun registeredNativeArchiveReportsPinnedAbi() {
        assertEquals(10u, tinyasr_version())
    }
}
