package tinyasr.internal.jni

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
import tinyasr.internal.transport.TransportFailure
import tinyasr.internal.transport.TransportFailureKind
import tinyasr.internal.transport.TransportOperation

/** Only the JVM runtime slice established by G2-03. Match the JVM's
 * architecture (including Rosetta), not the physical machine architecture. */
internal fun jvmRuntimePlatform(os: String, arch: String): String =
    if (os == "Mac OS X" && arch in setOf("aarch64", "arm64")) "macos-arm64"
    else throw runtimeFailure("unsupported JVM operating system/architecture")

private fun runtimeFailure(message: String) = TransportFailure(
    TransportOperation.CREATE, TransportFailureKind.UNSUPPORTED, message,
)

internal data class RuntimeManifest(val size: Int, val sha256: String) {
    init {
        require(size in 32..32*1024*1024 && digestPattern.matches(sha256)) { "invalid runtime size/digest" }
    }
    companion object {
        private val digestPattern = Regex("[0-9a-f]{64}")
        fun parse(bytes: ByteArray, platform: String): RuntimeManifest {
            require(bytes.size in 1..1024 && bytes.all { it == 10.toByte() || it in 32..126 }) { "invalid runtime manifest encoding" }
            val lines = bytes.decodeToString().split('\n')
            require(lines.size == 8 && lines.last().isEmpty()) { "invalid runtime manifest length" }
            val names = listOf("format", "platform", "abi", "size", "sha256", "archiveKey", "archiveSha256")
            val values = names.zip(lines).map { (key, line) ->
                require(line.startsWith("$key=")) { "invalid runtime manifest field" }
                line.substringAfter('=')
            }
            require(values[0] == "1" && values[1] == platform && values[2] == "10") { "incompatible runtime manifest" }
            val size = values[3].toIntOrNull()
            require(size != null && size in 32..32*1024*1024 && size.toString() == values[3]) { "invalid runtime size" }
            require(values.subList(4, 7).all(digestPattern::matches)) { "invalid runtime digest" }
            return RuntimeManifest(size, values[4])
        }
    }
}

/** One private, exclusive extraction per classloader; never search a user
 * cache or accept a caller-provided dylib. Same-user malicious processes
 * and attacker-controlled JARs/JVMs are outside this integrity boundary. */
internal class RuntimeExtraction private constructor(val library: Path, private val directory: Path) : AutoCloseable {
    override fun close() {
        Files.deleteIfExists(library)
        Files.deleteIfExists(directory)
    }

    companion object {
        fun extract(root: Path, manifest: RuntimeManifest, source: InputStream): RuntimeExtraction {
            // /var and other system temp aliases are resolved once. Refuse
            // an explicitly symlinked root itself; create only a private
            // child with atomically assigned owner-only permissions.
            require(Files.isDirectory(root, NOFOLLOW_LINKS)) { "runtime temp root is not a real directory" }
            val parent = root.toRealPath()
            val directory = Files.createTempDirectory(parent, "tinyasr-jni-", PosixFilePermissions.asFileAttribute(PosixFilePermissions.fromString("rwx------")))
            val library = directory.resolve("libtinyasr-jni.dylib")
            val result = RuntimeExtraction(library, directory)
            try {
                check(directory.toRealPath(NOFOLLOW_LINKS) == directory && library.parent == directory)
                val digest = MessageDigest.getInstance("SHA-256")
                val header = ByteArray(32)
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
                val mach = ByteBuffer.wrap(header).order(ByteOrder.LITTLE_ENDIAN)
                require(mach.getInt(0) == 0xfeedfacf.toInt() && mach.getInt(4) == 0x0100000c && mach.getInt(12) == 6) {
                    "runtime is not an arm64 Mach-O dylib"
                }
                require(Files.isRegularFile(library, NOFOLLOW_LINKS) && library.toRealPath(NOFOLLOW_LINKS) == library) { "unsafe runtime path" }
                return result
            } catch (failure: Throwable) {
                runCatching { result.close() }.exceptionOrNull()?.let(failure::addSuppressed)
                throw failure
            }
        }
    }
}

/** Resolve from the same physical production JAR that defines JniBindings;
 * never use general classpath resource search (which permits shadowing).
 * Program directory/class outputs and fat JAR rewrites are not this gate. */
internal object JvmRuntime {
    private val gate = Any()
    private var loaded = false
    private var failed: TransportFailure? = null

    fun ensureLoaded() = synchronized(gate) {
        if (loaded) return@synchronized
        failed?.let { throw it }
        try {
            val platform = jvmRuntimePlatform(System.getProperty("os.name", ""), System.getProperty("os.arch", ""))
            val code = JniBindings::class.java.protectionDomain.codeSource?.location
                ?: error("missing JNI artifact code source")
            require(JvmRuntime::class.java.classLoader === JniBindings::class.java.classLoader &&
                JvmRuntime::class.java.protectionDomain.codeSource?.location == code) { "split JNI runtime/binding classloader or artifact" }
            require(code.protocol == "file") { "JNI artifact must be a local JAR" }
            val jarPath = Path.of(code.toURI())
            require(Files.isRegularFile(jarPath, NOFOLLOW_LINKS)) { "JNI runtime requires packaged artifact" }
            val prefix = "tinyasr/runtime/$platform/"
            JarFile(jarPath.toFile(), true).use { jar ->
                val manifestName = prefix + "manifest.txt"
                val libraryName = prefix + "libtinyasr-jni.dylib"
                val entries = jar.entries().asSequence().filter { !it.isDirectory && it.name.startsWith("tinyasr/runtime/") }.toList()
                require(entries.size == 2 && entries.map { it.name }.toSet() == setOf(manifestName, libraryName)) { "wrong or duplicate runtime entries" }
                val manifest = jar.getInputStream(jar.getJarEntry(manifestName)).use {
                    RuntimeManifest.parse(it.readNBytes(1025), platform)
                }
                require(jar.getJarEntry(libraryName).size == manifest.size.toLong()) { "wrong runtime ZIP entry length" }
                jar.getInputStream(jar.getJarEntry(libraryName)).use { input ->
                    RuntimeExtraction.extract(Path.of(System.getProperty("java.io.tmpdir")), manifest, input).use { extraction ->
                        System.load(extraction.library.toString())
                        // On macOS unlinking a loaded Mach-O retains mapped
                        // pages. No persistent executable or shared cache.
                        check(JniBindings.version() == 10) { "unsupported native ABI" }
                    }
                }
            }
            loaded = true
        } catch (failure: TransportFailure) {
            failed = failure
            throw failure
        } catch (failure: Exception) {
            // Cache failure: no repeated extraction/load after a partial
            // load or ABI failure. Keep filesystem paths out of diagnostics.
            throw runtimeFailure("invalid or unavailable packaged JNI runtime: ${failure::class.simpleName}").also { failed = it }
        } catch (_: LinkageError) {
            throw runtimeFailure("packaged JNI runtime could not be linked").also { failed = it }
        }
    }
}

/** The JVM platform's internal entry point. Raw JniTransport.open is the
 * already-loaded bridge used by platform adapters and explicit JNI probes. */
internal object JvmTransport {
    fun open(asrPath: String, vadPath: String, paragraphPath: String? = null,
             lidModel: ByteArray? = null, lidVad: ByteArray? = null): JniTransport {
        JvmRuntime.ensureLoaded()
        return JniTransport.open(asrPath, vadPath, paragraphPath, lidModel, lidVad)
    }
}
