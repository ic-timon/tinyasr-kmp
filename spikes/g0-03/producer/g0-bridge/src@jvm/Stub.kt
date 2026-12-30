package spike

import java.nio.file.Files

private object NativeCall {
    external fun read(): Int
}
private val loaded = lazy {
    check(System.getProperty("os.name").startsWith("Mac"))
    check(System.getProperty("os.arch") in listOf("aarch64", "arm64"))
    val path = Files.createTempFile("tinyasr-g0stub-", ".dylib")
    path.toFile().deleteOnExit()
    val input = checkNotNull(NativeCall::class.java.getResourceAsStream("/native/macos-arm64/libg0stub.dylib")) {
        "Missing separately published desktop runtime JAR"
    }
    input.use { Files.copy(it, path, java.nio.file.StandardCopyOption.REPLACE_EXISTING) }
    System.load(path.toString())
}
actual fun stubValue(): Int {
    loaded.value
    return NativeCall.read()
}
