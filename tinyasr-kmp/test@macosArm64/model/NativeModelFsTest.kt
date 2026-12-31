@file:OptIn(kotlinx.cinterop.ExperimentalForeignApi::class)
package io.github.ictimon.tinyasr

import kotlinx.cinterop.*
import platform.posix.*
import kotlin.test.*

class NativeModelFsTest {
    @Test fun rejectStableNonregularInputsAndReadOwnedRegularFile() = memScoped {
        val directory = checkNotNull(mkdtemp("/private/tmp/tinyasr-model-special.XXXXXX".cstr.getPointer(this))).toKString()
        val fifo = "$directory/pipe"
        val regular = "$directory/regular"
        try {
            assertEquals(0, mkfifo(fifo, 384u))
            val fs = modelFs()
            assertFailsWith<AsrException.ModelUnavailable> { fs.read(directory).close() }
            assertFailsWith<AsrException.ModelUnavailable> { fs.read(fifo).close() }
            fs.writeNew(regular).use { it.write(byteArrayOf(42), 1) }
            fs.read(regular).use {
                val buffer = ByteArray(1)
                assertEquals(1, it.read(buffer))
                assertEquals(42, buffer[0].toInt())
                assertEquals(-1, it.read(buffer))
            }
        } finally {
            // Only exact synthetic paths in the unique test directory.
            unlink(regular)
            unlink(fifo)
            assertEquals(0, rmdir(directory))
        }
    }
}
