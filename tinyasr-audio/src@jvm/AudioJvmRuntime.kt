package top.aporia.tinyasr.audio

import java.io.InputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.file.Files
import java.nio.file.LinkOption.NOFOLLOW_LINKS
import java.nio.file.Path
import java.nio.file.StandardOpenOption.CREATE_NEW
import java.nio.file.StandardOpenOption.WRITE
import java.nio.file.attribute.PosixFilePermissions
import java.security.MessageDigest
import java.util.jar.JarFile
import java.util.concurrent.TimeUnit

internal enum class AudioJvmPlatform(val id:String,val library:String,val headerSize:Int) {
    MAC("macos-arm64","libtinyasr-mac-capture.dylib",32),
    LINUX("linux-x64","libtinyasr-linux-capture.so",64),
    LINUX_ARM64("linux-arm64","libtinyasr-linux-capture.so",64);
    val prefix get() = "tinyasr/audio/runtime/$id/"
    val resource get() = prefix + library
    val manifest get() = prefix + "manifest.txt"
}
private fun audioPlatform(): AudioJvmPlatform {
    val os = System.getProperty("os.name","")
    val arch = System.getProperty("os.arch","")
    return when {
        os == "Mac OS X" && arch in setOf("aarch64","arm64") -> AudioJvmPlatform.MAC
        os == "Linux" && arch in setOf("amd64","x86_64") -> AudioJvmPlatform.LINUX
        os == "Linux" && arch in setOf("aarch64","arm64") -> AudioJvmPlatform.LINUX_ARM64
        else -> throw CaptureException(CaptureFault.Unsupported)
    }
}

internal data class AudioRuntimeManifest(val size: Int, val sha256: String) {
    init {
        require(size in 32..32*1024*1024 && sha256.matches(Regex("[0-9a-f]{64}")))
    }
    companion object {
        fun parse(bytes: ByteArray, platform: AudioJvmPlatform = AudioJvmPlatform.MAC): AudioRuntimeManifest {
            require(bytes.size in 1..1024 && bytes.all { it == 10.toByte() || it in 32..126 })
            val fields = bytes.decodeToString().split('\n')
            require(fields.size == 6 && fields.last().isEmpty())
            require(fields[0] == "format=1" && fields[1] == "platform=${platform.id}" && fields[2] == "abi=1")
            require(fields[3].startsWith("size=") && fields[4].startsWith("sha256="))
            val size = fields[3].substringAfter('=').toInt()
            require(fields[3] == "size=$size")
            return AudioRuntimeManifest(size, fields[4].substringAfter('='))
        }
    }
}
private fun validateAudioHeader(header: ByteArray, platform: AudioJvmPlatform) {
    val bytes = ByteBuffer.wrap(header).order(ByteOrder.LITTLE_ENDIAN)
    if(platform==AudioJvmPlatform.MAC) require(bytes.getInt(0) == 0xfeedfacf.toInt() && bytes.getInt(4) == 0x0100000c && bytes.getInt(12) == 6)
    else require(bytes.getInt(0)==0x464c457f && header[4]==2.toByte() && header[5]==1.toByte() &&
        header[6]==1.toByte() && (header[7]==0.toByte() || header[7]==3.toByte()) &&
        bytes.getShort(16).toInt()==3 && bytes.getShort(18).toInt()==(if(platform==AudioJvmPlatform.LINUX_ARM64)183 else 62) &&
        bytes.getInt(20)==1 && bytes.getShort(52).toInt()==64) { "audio ELF architecture/header mismatch" }
}

/**
 * POSIX pathname protection on trusted hosts (currently verified on macOS). Resolve system aliases
 * (e.g. /var -> /private/var) once, then inspect every physical ancestor.
 * A private child is not enough if another UID can rename its ancestor.
 * This is not an ACL audit or protection against the same UID/root/JVM.
 */
private fun trustedTempRoot(root: Path): Path {
    require(Files.isDirectory(root, NOFOLLOW_LINKS)) { "runtime temp root is not a real directory" }
    val physical = root.toRealPath()
    // Fixed system id tool reports effective uid, unlike the JDK's
    // UnixSystem#getUid (real uid). No shell or PATH search. Fail closed if
    // unsupported/unavailable; an ordinary trusted JVM inherits its euid
    // into the child. No setuid JVM deployment is supported.
    val process = ProcessBuilder("/usr/bin/id", "-u").redirectError(ProcessBuilder.Redirect.DISCARD).start()
    val uid = try {
        require(process.waitFor(5, TimeUnit.SECONDS) && process.exitValue() == 0) { "cannot determine runtime uid" }
        process.inputStream.use { stream ->
            val value = stream.readNBytes(32).decodeToString().trim()
            require(value.isNotEmpty() && value.all { it in '0'..'9' }) { "invalid runtime uid" }
            requireNotNull(value.toLongOrNull()?.takeIf { it in 0..0xffff_ffffL }) { "invalid runtime uid" }
        }
    } finally {
        if (process.isAlive) process.destroyForcibly()
    }
    for (directory in generateSequence(physical) { it.parent }.toList().asReversed()) {
        val attributes = Files.readAttributes(directory, "unix:uid,mode", NOFOLLOW_LINKS)
        val owner = (attributes["uid"] as? Int)?.toUInt()?.toLong()
        val mode = attributes["mode"] as? Int
        require(owner != null && mode != null && mode and 0xf000 == 0x4000) { "unknown runtime temp directory attributes" }
        require(owner == 0L || owner == uid) { "untrusted runtime temp directory owner" }
        // group/world write bits 0022; sticky bit 01000. Trusted sticky
        // /private/tmp is allowed; nonsticky shared ancestors are not.
        require(mode and 0x12 == 0 || mode and 0x200 != 0) { "unsafe writable runtime temp ancestor" }
    }
    return physical
}

/** One private, exclusive extraction per classloader; never search a user
 * cache or accept a caller-provided native library. Same-user malicious processes
 * and attacker-controlled JARs/JVMs are outside this integrity boundary. */
internal class AudioRuntimeExtraction private constructor(val library: Path, private val directory: Path) : AutoCloseable {
    override fun close() {
        Files.deleteIfExists(library)
        Files.deleteIfExists(directory)
    }

    companion object {
        fun extract(root: Path, manifest: AudioRuntimeManifest, source: InputStream, platform:AudioJvmPlatform=AudioJvmPlatform.MAC): AudioRuntimeExtraction {
            val parent = trustedTempRoot(root)
            val directory = Files.createTempDirectory(parent, "tinyasr-audio-jni-", PosixFilePermissions.asFileAttribute(PosixFilePermissions.fromString("rwx------")))
            val library = directory.resolve(platform.library)
            val result = AudioRuntimeExtraction(library, directory)
            try {
                check(directory.toRealPath(NOFOLLOW_LINKS) == directory && library.parent == directory)
                val digest = MessageDigest.getInstance("SHA-256")
                val header = ByteArray(platform.headerSize)
                var total = 0
                Files.newByteChannel(library, setOf(CREATE_NEW, WRITE),
                    PosixFilePermissions.asFileAttribute(PosixFilePermissions.fromString("rw-------"))).use { out ->
                    val buffer = ByteArray(64*1024)
                    while (true) {
                        val n = source.read(buffer)
                        if (n == -1) break
                        require(n > 0 && n <= manifest.size - total) { "runtime length exceeds manifest" }
                        if (total < header.size) buffer.copyInto(header, total, 0, minOf(n, header.size-total))
                        digest.update(buffer, 0, n)
                        val bytes = ByteBuffer.wrap(buffer, 0, n)
                        while (bytes.hasRemaining()) out.write(bytes)
                        total += n
                    }
                }
                require(total == manifest.size && digest.digest().toHexString() == manifest.sha256) { "runtime digest/size mismatch" }
                require(total >= header.size) { "truncated runtime header" }
                validateAudioHeader(header,platform)
                require(Files.isRegularFile(library, NOFOLLOW_LINKS) && library.toRealPath(NOFOLLOW_LINKS) == library) { "unsafe runtime path" }
                return result
            } catch (failure: Throwable) {
                runCatching { result.close() }.exceptionOrNull()?.let(failure::addSuppressed)
                throw failure
            }
        }
    }
}

/** Same defining physical JAR only; no classpath or ambient native path.
 * The artifact and JVM are trusted inputs, not a publisher signature/ACL audit. */
internal object AudioJvmRuntime {
    private var attempted = false
    private var loaded = false
    private var failure: CaptureException? = null
    @Synchronized fun ensureLoaded() {
        if (loaded) return
        failure?.let { throw it }
        if (attempted) throw CaptureException(CaptureFault.BackendFailure)
        attempted = true
        try {
            val platform=audioPlatform()
            val code = MacJniBindings::class.java.protectionDomain.codeSource?.location
                ?: error("missing capture artifact")
            require(AudioJvmRuntime::class.java.classLoader === MacJniBindings::class.java.classLoader &&
                AudioJvmRuntime::class.java.protectionDomain.codeSource?.location == code && code.protocol == "file")
            val path = Path.of(code.toURI())
            require(Files.isRegularFile(path, NOFOLLOW_LINKS))
            JarFile(path.toFile(), true).use { jar ->
                val entries = jar.entries().asSequence().filter {
                    !it.isDirectory && it.name.startsWith("tinyasr/audio/runtime/")
                }.map { it.name }.toList()
                require(entries.size == 2 && entries.toSet() == setOf(platform.manifest, platform.resource))
                val manifest = jar.getInputStream(jar.getJarEntry(platform.manifest)).use {
                    AudioRuntimeManifest.parse(it.readNBytes(1025),platform)
                }
                require(jar.getJarEntry(platform.resource).size == manifest.size.toLong())
                jar.getInputStream(jar.getJarEntry(platform.resource)).use { input ->
                    AudioRuntimeExtraction.extract(Path.of(System.getProperty("java.io.tmpdir")), manifest, input,platform).use {
                        System.load(it.library.toString())
                        check(MacJniBindings.version() == 1)
                    }
                }
            }
            loaded = true
        } catch (_: Exception) {
            throw CaptureException(CaptureFault.Unsupported).also { failure = it }
        } catch (_: UnsatisfiedLinkError) {
            throw CaptureException(CaptureFault.Unsupported).also { failure = it }
        }
    }
}

// No initializer starts, queries or loads a native device. Loading is
// admitted only by the explicit authorized backend's version check.
internal object MacJniBindings {
    external fun version(): Int
    external fun prepare(format: IntArray): Long
    external fun start(token: Long): Int
    external fun read(token: Long, destination: FloatArray, metadata: LongArray): Int
    external fun status(token: Long): Int
    external fun seal(token: Long): Int
    external fun abort(token: Long, reason: Int): Int
    external fun close(token: Long, terminal: IntArray): Int
}
internal object PackagedMacCalls : MacCalls {
    override fun version(): Int { AudioJvmRuntime.ensureLoaded(); return MacJniBindings.version() }
    override fun prepare(format: IntArray) = MacJniBindings.prepare(format)
    override fun start(token: Long) = MacJniBindings.start(token)
    override fun read(token: Long, destination: FloatArray, metadata: LongArray) = MacJniBindings.read(token, destination, metadata)
    override fun status(token: Long) = MacJniBindings.status(token)
    override fun seal(token: Long) = MacJniBindings.seal(token)
    override fun abort(token: Long, reason: Int) = MacJniBindings.abort(token, reason)
    override fun close(token: Long, terminal: IntArray) = MacJniBindings.close(token, terminal)
}
