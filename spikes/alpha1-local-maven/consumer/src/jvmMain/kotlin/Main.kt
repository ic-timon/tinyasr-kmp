import kotlinx.coroutines.runBlocking
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.file.Files
import java.nio.file.Path
fun main()=runBlocking {
    val root=checkNotNull(System.getenv("TINYASR_PUBLIC_FIXTURES"))
    val b=Files.readAllBytes(Path.of("$root/pcm/en.f32le"))
    val pcm=FloatArray(b.size/4)
    ByteBuffer.wrap(b).order(ByteOrder.LITTLE_ENDIAN).asFloatBuffer().get(pcm)
    smoke(root,pcm)
}
