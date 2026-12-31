package io.github.ictimon.tinyasr.audio.proposal

/** Test-only explicit scratch library path; never a public/packaged loader. */
internal object DesktopJni : DesktopCalls {
    init {
        val path=checkNotNull(System.getenv("TINYASR_DESKTOP_FAKE_LIBRARY")) {
            "explicit verified scratch synthetic desktop JNI library required"
        }
        val file=java.nio.file.Path.of(path)
        require(file.isAbsolute && java.nio.file.Files.isRegularFile(file,java.nio.file.LinkOption.NOFOLLOW_LINKS))
        require(java.nio.file.Files.size(file) in 1..8L*1024*1024)
        val expected=checkNotNull(System.getenv("TINYASR_DESKTOP_FAKE_SHA256"))
        require(expected.matches(Regex("[0-9a-f]{64}")))
        val actual=java.security.MessageDigest.getInstance("SHA-256")
        java.nio.file.Files.newInputStream(file).use { input ->
            val buffer=ByteArray(8192)
            while(true){val n=input.read(buffer);if(n<0)break;actual.update(buffer,0,n)}
        }
        check(java.util.HexFormat.of().formatHex(actual.digest())==expected){"synthetic JNI digest mismatch"}
        System.load(file.toRealPath().toString())
    }
    external override fun version():Int
    external override fun create(rate:Int,channels:Int,capacity:Int):Long
    external override fun start(token:Long):Int
    external override fun pushFake(token:Long,firstFrame:Long,interleaved:FloatArray,frames:Int):Int
    external override fun read(token:Long,destination:FloatArray,metadata:LongArray):Int
    external override fun status(token:Long):Int
    external override fun seal(token:Long):Int
    external override fun abort(token:Long,reason:Int):Int
    external override fun close(token:Long,terminal:IntArray):Int
}
internal actual fun desktopHarnessCalls():DesktopCalls=DesktopJni
