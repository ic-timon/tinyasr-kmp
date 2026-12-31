@file:OptIn(kotlinx.cinterop.ExperimentalForeignApi::class)

import io.github.ictimon.tinyasr.*
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.*
import kotlinx.cinterop.*
import platform.posix.*

fun pcmFile(path: String): FloatArray = memScoped {
    val file = fopen(path, "rb") ?: error("fixture is not readable")
    try {
        check(fseek(file, 0, SEEK_END) == 0)
        val count = ftell(file)
        check(count > 0 && count <= 64L * 1024 * 1024 && count % 4 == 0L)
        rewind(file)
        val bytes = ByteArray(count.toInt())
        bytes.usePinned { check(fread(it.addressOf(0), 1uL, count.toULong(), file) == count.toULong()) }
        FloatArray(bytes.size / 4) { i ->
            val j = i * 4
            Float.fromBits((bytes[j].toInt() and 255) or ((bytes[j + 1].toInt() and 255) shl 8) or
                ((bytes[j + 2].toInt() and 255) shl 16) or ((bytes[j + 3].toInt() and 255) shl 24))
        }
    } finally { check(fclose(file) == 0) }
}

fun overwriteFixture(path: String, bytes: ByteArray) {
    val file = fopen(path, "wb") ?: error("owned fixture open failed")
    try { bytes.usePinned { check(fwrite(it.addressOf(0), 1uL, bytes.size.toULong(), file) == bytes.size.toULong()) } }
    finally { check(fclose(file) == 0) }
}
fun removeFixture(path: String) { check(unlink(path) == 0) }
fun linkFixture(path: String, target: String) { check(symlink(target, path) == 0) }
