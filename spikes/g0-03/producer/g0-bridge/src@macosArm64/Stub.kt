package spike

import kotlinx.cinterop.ExperimentalForeignApi
import g0stub.stub_value

@OptIn(ExperimentalForeignApi::class)
actual fun stubValue(): Int = stub_value()
