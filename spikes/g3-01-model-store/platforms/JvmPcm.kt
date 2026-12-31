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

fun overwriteFixture(path: String, bytes: ByteArray) { Files.write(Path.of(path), bytes) }
fun removeFixture(path: String) { Files.delete(Path.of(path)) }
fun linkFixture(path: String, target: String) { Files.createSymbolicLink(Path.of(path), Path.of(target)) }
