import io.github.ictimon.tinyasr.*
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.*
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.file.Files
import java.nio.file.Path

fun pcmFile(path: String): FloatArray {
    val bytes = Files.readAllBytes(Path.of(path))
    require(bytes.size % 4 == 0)
    val buffer = ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN).asFloatBuffer()
    return FloatArray(buffer.remaining()).also { buffer.get(it) }
}


fun fileChunks(path: String): Flow<ByteArray> = flow {
    Files.newInputStream(Path.of(path)).use { input ->
        val block = ByteArray(64 * 1024)
        while (true) {
            currentCoroutineContext().ensureActive()
            val count = input.read(block)
            if (count < 0) break
            check(count > 0)
            emit(block.copyOf(count))
        }
    }
}

fun overwriteReceipt(path: String, bytes: ByteArray) { Files.write(Path.of(path), bytes) }
fun removeReceipt(path: String) { Files.delete(Path.of(path)) }
