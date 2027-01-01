package top.aporia.tinyasr.internal.jni

import java.io.InputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.file.Files
import java.nio.file.LinkOption.NOFOLLOW_LINKS
import java.nio.file.Path
import java.nio.file.StandardOpenOption.CREATE_NEW
import java.nio.file.StandardOpenOption.WRITE
import java.nio.file.attribute.PosixFilePermissions
import java.nio.file.attribute.BasicFileAttributes
import java.nio.file.attribute.AclEntry
import java.nio.file.attribute.AclEntryFlag
import java.nio.file.attribute.AclEntryPermission
import java.nio.file.attribute.AclEntryType
import java.nio.file.attribute.AclFileAttributeView
import java.nio.file.attribute.FileAttribute
import java.nio.file.attribute.UserPrincipal
import java.nio.file.FileSystemException
import java.util.EnumSet
import java.security.MessageDigest
import java.util.jar.JarFile
import java.util.concurrent.TimeUnit
import top.aporia.tinyasr.internal.transport.TransportFailure
import top.aporia.tinyasr.internal.transport.TransportFailureKind
import top.aporia.tinyasr.internal.transport.TransportOperation

/** Fixed candidate resource identities; only Mac arm64 is currently
 * packaged and host-tested. A Linux leaf must come from a separately
 * verified producer, not a runtime search. Windows also requires a private ACL-protected extraction. */
internal enum class JvmRuntimePlatform(val id: String, val libraryName: String, val headerSize: Int) {
    MACOS_ARM64("macos-arm64", "libtinyasr-jni.dylib", 32),
    LINUX_X64("linux-x64", "libtinyasr-jni.so", 64),
    LINUX_ARM64("linux-arm64", "libtinyasr-jni.so", 64),
    WINDOWS_X64("windows-x64", "tinyasr-jni.dll", 4096);

    val prefix get() = "tinyasr/runtime/$id/"
    val manifestName get() = prefix + "manifest.txt"
    val resourceName get() = prefix + libraryName
}

/** Match the JVM architecture (including Rosetta), not the physical host. */
internal fun jvmRuntimePlatform(os: String, arch: String): JvmRuntimePlatform {
    val arm64 = arch == "aarch64" || arch == "arm64"
    val x64 = arch == "amd64" || arch == "x86_64"
    return when {
        os == "Mac OS X" && arm64 -> JvmRuntimePlatform.MACOS_ARM64
        os == "Linux" && x64 -> JvmRuntimePlatform.LINUX_X64
        os == "Linux" && arm64 -> JvmRuntimePlatform.LINUX_ARM64
        (os == "Windows" || os.startsWith("Windows ")) && x64 -> JvmRuntimePlatform.WINDOWS_X64
        else -> throw runtimeFailure("unsupported JVM operating system/architecture")
    }
}

/** Identity check only; platform producers must separately verify actual
 * shared-library dependencies, ABI and minimum supported host. */
internal fun validateRuntimeHeader(platform: JvmRuntimePlatform, header: ByteArray) {
    require(platform.headerSize > 0 && header.size >= platform.headerSize) { "invalid runtime header length/platform" }
    val bytes = ByteBuffer.wrap(header).order(ByteOrder.LITTLE_ENDIAN)
    if (platform == JvmRuntimePlatform.MACOS_ARM64) {
        require(bytes.getInt(0) == 0xfeedfacf.toInt() && bytes.getInt(4) == 0x0100000c && bytes.getInt(12) == 6) {
            "runtime is not an arm64 Mach-O dylib"
        }
    } else if (platform == JvmRuntimePlatform.WINDOWS_X64) {
        val pe = bytes.getInt(0x3c)
        require(bytes.getShort(0).toInt() == 0x5a4d && pe in 64..header.size-26 &&
            bytes.getInt(pe) == 0x4550 && bytes.getShort(pe+4).toInt() == 0x8664 &&
            bytes.getShort(pe+22).toInt() and 0x2000 != 0 &&
            bytes.getShort(pe+24).toInt() == 0x20b) { "runtime is not an x64 PE32+ DLL" }
    } else {
        val machine = if (platform == JvmRuntimePlatform.LINUX_X64) 62 else 183
        require(bytes.getInt(0) == 0x464c457f && header[4] == 2.toByte() &&
            header[5] == 1.toByte() && header[6] == 1.toByte() &&
            (header[7] == 0.toByte() || header[7] == 3.toByte()) &&
            bytes.getShort(16).toInt() == 3 && bytes.getShort(18).toInt() == machine &&
            bytes.getInt(20) == 1 && bytes.getShort(52).toInt() == 64) {
            "runtime is not a matching little-endian ELF64 shared object"
        }
    }
}

/** Exact single-platform leaf resource pair, no alternate platform or
 * general classpath lookup. */
internal fun requireRuntimeEntries(platform: JvmRuntimePlatform, names: List<String>) {
    if (names.none { it.startsWith(platform.prefix) })
        throw runtimeFailure("packaged JNI runtime unavailable for ${platform.id}")
    require(names.size == 2 && names.toSet() == setOf(platform.manifestName, platform.resourceName)) {
        "wrong or duplicate runtime entries"
    }
}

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
/** Windows ACL admission for ordinary local NTFS, fail closed on unknown
 * owners, nonlocal roots, or writable/deletable ancestry. Administrator,
 * SYSTEM and current-user writers are the explicit trusted boundary. */
private class WindowsAdmission(val category: String) : IllegalArgumentException("Windows runtime admission: $category")

private inline fun <T> windowsGate(category: String, action: () -> T): T = try { action() }
catch (failure: WindowsAdmission) { throw failure }
catch (_: Exception) { throw WindowsAdmission(category) }

private fun windowsRequire(ok: Boolean, category: String) {
    if (!ok) throw WindowsAdmission(category)
}

private class WindowsTemp(root: Path) {
    val physical = windowsGate("temp-resolution") { root.toRealPath() }
    private val lookup = physical.fileSystem.userPrincipalLookupService
    private val trusted = windowsGate("trusted-principal-lookup") {
        setOf(lookup.lookupPrincipalByName(System.getProperty("user.name")),
            lookup.lookupPrincipalByName("NT AUTHORITY\\SYSTEM"),
            lookup.lookupPrincipalByName("BUILTIN\\Administrators"))
    }
    private val ancestryDanger = setOf(AclEntryPermission.DELETE, AclEntryPermission.DELETE_CHILD,
        AclEntryPermission.WRITE_ACL, AclEntryPermission.WRITE_OWNER)
    private val privateDanger = ancestryDanger + setOf(AclEntryPermission.WRITE_DATA,
        AclEntryPermission.APPEND_DATA, AclEntryPermission.WRITE_ATTRIBUTES,
        AclEntryPermission.WRITE_NAMED_ATTRS)

    private fun localDrive(path: Path): Boolean {
        val drive = path.root?.toString() ?: return false
        return drive.length == 3 && (drive[0] in 'A'..'Z' || drive[0] in 'a'..'z') &&
            drive[1] == ':' && drive[2] == '\\'
    }

    init {
        val lexical = root.toAbsolutePath()
        windowsRequire(root.isAbsolute && localDrive(lexical) && localDrive(physical) &&
            lexical.root == physical.root && lexical.none { it.toString() in setOf(".", "..") },
            "temp-local-drive")
        // Windows' ordinary JVM temp spelling may use DOS short names.
        // Admit a canonical alias only after independently checking every
        // lexical component without following reparse points. Then check
        // all canonical ancestors and their ACLs as before.
        for (path in generateSequence(lexical) { it.parent }.toList().asReversed()) {
            windowsGate("temp-lexical-path") {
                val attrs = Files.readAttributes(path, BasicFileAttributes::class.java, NOFOLLOW_LINKS)
                windowsRequire(attrs.isDirectory && !attrs.isOther && !attrs.isSymbolicLink, "temp-lexical-reparse")
            }
        }
        windowsRequire(windowsGate("temp-alias") { Files.isSameFile(lexical, physical) }, "temp-alias-mismatch")
        for (path in generateSequence(physical) { it.parent }.toList().asReversed()) {
            windowsGate("ancestry-path") {
                val attrs = Files.readAttributes(path, BasicFileAttributes::class.java, NOFOLLOW_LINKS)
                windowsRequire(path.toRealPath() == path && attrs.isDirectory && !attrs.isOther && !attrs.isSymbolicLink, "ancestry-reparse")
            }
            checkAcl(path, if (path == physical) privateDanger else ancestryDanger,
                if (path == physical) "temp" else "ancestor")
        }
    }

    private fun checkAcl(path: Path, dangerous: Set<AclEntryPermission>, stage: String) {
        windowsGate("$stage-acl-read") {
            val view = requireNotNull(Files.getFileAttributeView(path, AclFileAttributeView::class.java, NOFOLLOW_LINKS))
            val acl = view.acl
            windowsRequire(view.owner in trusted && acl.isNotEmpty(), "$stage-acl-owner")
            windowsRequire(acl.none { entry ->
                entry.type() == AclEntryType.ALLOW && AclEntryFlag.INHERIT_ONLY !in entry.flags() &&
                    entry.principal() !in trusted && entry.permissions().any { it in dangerous }
            }, "$stage-acl-writer")
        }
    }

    fun directory(): Path {
        val entries = trusted.map { principal ->
            AclEntry.newBuilder().setType(AclEntryType.ALLOW).setPrincipal(principal)
                .setPermissions(EnumSet.allOf(AclEntryPermission::class.java))
                .setFlags(AclEntryFlag.DIRECTORY_INHERIT, AclEntryFlag.FILE_INHERIT).build()
        }
        val attribute = object : FileAttribute<List<AclEntry>> {
            override fun name() = "acl:acl"
            override fun value() = entries
        }
        val path = windowsGate("private-directory-create") { Files.createTempDirectory(physical, "tinyasr-jni-", attribute) }
        try { verify(path) } catch (failure: Throwable) {
            runCatching { Files.deleteIfExists(path) }; throw failure
        }
        return path
    }

    fun verify(path: Path) {
        val attrs = windowsGate("private-path-read") { Files.readAttributes(path, BasicFileAttributes::class.java, NOFOLLOW_LINKS) }
        windowsRequire(path.toRealPath() == path && !attrs.isOther && !attrs.isSymbolicLink, "private-reparse")
        checkAcl(path, EnumSet.allOf(AclEntryPermission::class.java), if (attrs.isDirectory) "private-directory" else "private-file")
    }
}

private class RuntimeHeaderMismatch : IllegalArgumentException("runtime architecture/header mismatch")

internal class RuntimeExtraction private constructor(val library: Path, private val directory: Path, private val windows: Boolean = false) : AutoCloseable {
    override fun close() {
        try {
            Files.deleteIfExists(library)
            Files.deleteIfExists(directory)
        } catch (failure: FileSystemException) {
            if (!windows) throw failure
            // Windows may lock a mapped DLL for the process lifetime.
            // Never reuse or overwrite it; retry at shutdown, best effort.
            directory.toFile().deleteOnExit()
            library.toFile().deleteOnExit()
        }
    }

    companion object {
        fun extract(root: Path, manifest: RuntimeManifest, source: InputStream,
                    platform: JvmRuntimePlatform = JvmRuntimePlatform.MACOS_ARM64): RuntimeExtraction {
            require(platform.headerSize > 0) { "runtime extraction unsupported for this platform" }
            val windows = if (platform == JvmRuntimePlatform.WINDOWS_X64) WindowsTemp(root) else null
            val directory = windows?.directory() ?: Files.createTempDirectory(trustedTempRoot(root), "tinyasr-jni-", PosixFilePermissions.asFileAttribute(PosixFilePermissions.fromString("rwx------")))
            val library = directory.resolve(platform.libraryName)
            val result = RuntimeExtraction(library, directory, windows != null)
            try {
                check(directory.toRealPath(NOFOLLOW_LINKS) == directory && library.parent == directory)
                val digest = MessageDigest.getInstance("SHA-256")
                val header = ByteArray(platform.headerSize)
                var total = 0
                val attributes = if (windows != null) emptyArray() else arrayOf(PosixFilePermissions.asFileAttribute(PosixFilePermissions.fromString("rw-------")))
                Files.newByteChannel(library, setOf(CREATE_NEW, WRITE), *attributes).use { out ->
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
                require(total >= platform.headerSize) { "truncated runtime header" }
                try { validateRuntimeHeader(platform, header) }
                catch (_: IllegalArgumentException) { throw RuntimeHeaderMismatch() }
                require(Files.isRegularFile(library, NOFOLLOW_LINKS) && library.toRealPath(NOFOLLOW_LINKS) == library) { "unsafe runtime path" }
                windows?.verify(library)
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
    private var attempted = false
    private var failed: TransportFailure? = null

    fun ensureLoaded() = synchronized(gate) {
        if (loaded) return@synchronized
        failed?.let { throw it }
        // Latch before native admission: even a fatal JVM Error that
        // escapes this invocation cannot authorize a second load attempt.
        if (attempted) throw runtimeFailure("packaged JNI runtime admission already attempted")
        attempted = true
        var windowsStage: String? = null
        try {
            val platform = jvmRuntimePlatform(System.getProperty("os.name", ""), System.getProperty("os.arch", ""))
            if (platform == JvmRuntimePlatform.WINDOWS_X64) windowsStage = "code-source"
            val code = JniBindings::class.java.protectionDomain.codeSource?.location
                ?: error("missing JNI artifact code source")
            require(JvmRuntime::class.java.classLoader === JniBindings::class.java.classLoader &&
                JvmRuntime::class.java.protectionDomain.codeSource?.location == code) { "split JNI runtime/binding classloader or artifact" }
            require(code.protocol == "file") { "JNI artifact must be a local JAR" }
            val jarPath = Path.of(code.toURI())
            require(Files.isRegularFile(jarPath, NOFOLLOW_LINKS)) { "JNI runtime requires packaged artifact" }
            JarFile(jarPath.toFile(), true).use { jar ->
                if (windowsStage != null) windowsStage = "resource-entries"
                val entries = jar.entries().asSequence().filter { !it.isDirectory && it.name.startsWith("tinyasr/runtime/") }.toList()
                requireRuntimeEntries(platform, entries.map { it.name })
                if (windowsStage != null) windowsStage = "resource-manifest"
                val manifest = jar.getInputStream(jar.getJarEntry(platform.manifestName)).use {
                    RuntimeManifest.parse(it.readNBytes(1025), platform.id)
                }
                require(jar.getJarEntry(platform.resourceName).size == manifest.size.toLong()) { "wrong runtime ZIP entry length" }
                if (windowsStage != null) windowsStage = "resource-extraction"
                jar.getInputStream(jar.getJarEntry(platform.resourceName)).use { input ->
                    RuntimeExtraction.extract(Path.of(System.getProperty("java.io.tmpdir")), manifest, input, platform).use { extraction ->
                        if (windowsStage != null) windowsStage = "native-load"
                        System.load(extraction.library.toString())
                        if (windowsStage != null) windowsStage = "native-abi"
                        // POSIX unlinks the mapped library; Windows retains
                        // only its own private locked DLL until possible cleanup.
                        check(JniBindings.version() == 10) { "unsupported native ABI" }
                    }
                }
            }
            loaded = true
        } catch (failure: TransportFailure) {
            failed = failure
            throw failure
        } catch (failure: WindowsAdmission) {
            throw runtimeFailure("Windows JNI admission failed: "+failure.category).also { failed = it }
        } catch (_: RuntimeHeaderMismatch) {
            throw runtimeFailure("packaged JNI runtime architecture/header mismatch").also { failed = it }
        } catch (failure: Exception) {
            // Cache failure: no repeated extraction/load after a partial
            // load or ABI failure. Keep filesystem paths out of diagnostics.
            val message = windowsStage?.let { "Windows JNI admission failed: $it" }
                ?: "invalid or unavailable packaged JNI runtime: ${failure::class.simpleName}"
            throw runtimeFailure(message).also { failed = it }
        } catch (_: UnsatisfiedLinkError) {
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
