package io.github.ictimon.tinyasr.audio.proposal

/** Internal dedicated scratch validation only; no packaged or implicit loader. */
internal object MacJni:MacCalls {
    init {
        val path=java.nio.file.Path.of(checkNotNull(System.getenv("TINYASR_MAC_CAPTURE_LIBRARY")))
        require(path.isAbsolute && java.nio.file.Files.isRegularFile(path,java.nio.file.LinkOption.NOFOLLOW_LINKS))
        require(java.nio.file.Files.size(path) in 1..32L*1024*1024)
        val expected=checkNotNull(System.getenv("TINYASR_MAC_CAPTURE_SHA256"))
        require(expected.matches(Regex("[0-9a-f]{64}")))
        val actual=java.security.MessageDigest.getInstance("SHA-256")
        java.nio.file.Files.newInputStream(path).use{stream->
            val buffer=ByteArray(8192)
            while(true){val n=stream.read(buffer);if(n<0)break;actual.update(buffer,0,n)}
        }
        check(java.util.HexFormat.of().formatHex(actual.digest())==expected)
        System.load(path.toRealPath().toString())
        check(version()==1)
    }
    external override fun version():Int
    external override fun prepare(format:IntArray):Long
    external override fun start(token:Long):Int
    external override fun read(token:Long,destination:FloatArray,metadata:LongArray):Int
    external override fun status(token:Long):Int
    external override fun seal(token:Long):Int
    external override fun abort(token:Long,reason:Int):Int
    external override fun close(token:Long,terminal:IntArray):Int
}
internal actual fun macHarnessCalls():MacCalls=MacJni
