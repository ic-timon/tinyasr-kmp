import top.aporia.tinyasr.*
import kotlinx.coroutines.runBlocking
import java.nio.file.Path

fun main() = runBlocking {
    check(System.getProperty("os.name").startsWith("Windows"))
    check(System.getProperty("os.arch") in setOf("amd64", "x86_64"))
    val root = Path.of(checkNotNull(System.getenv("TINYASR_PUBLIC_FIXTURES")))
    val config = TinyAsrConfig(listOf(
        ModelAsset("asr", root.resolve("asr.placeholder").toString()),
        ModelAsset("vad", root.resolve("vad.placeholder").toString()),
    ))
    try {
        openTinyAsr(config).close()
        error("unverified Windows native loader was admitted")
    } catch (failure: AsrException.Unsupported) {
        check(failure.message == "Windows packaged JNI admission not yet verified")
        println("PASS Windows x64 packaged SDK explicitly unsupported")
    }
}
