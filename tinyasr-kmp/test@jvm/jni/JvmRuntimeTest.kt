package tinyasr.internal.jni

import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.attribute.PosixFilePermissions
import java.security.MessageDigest
import java.util.concurrent.Callable
import java.util.concurrent.Executors
import kotlin.test.*
import org.junit.jupiter.api.Assumptions.assumeTrue
import tinyasr.internal.transport.TransportFailure
import tinyasr.internal.transport.TransportFailureKind

class JvmRuntimeTest {
    private val header = ByteBuffer.allocate(32).order(ByteOrder.LITTLE_ENDIAN)
        .putInt(0xfeedfacf.toInt()).putInt(0x0100000c).putInt(0).putInt(6).array()
    private fun manifest(bytes: ByteArray = header) = RuntimeManifest(bytes.size, MessageDigest.getInstance("SHA-256").digest(bytes).toHexString())
    private fun encoded() = ("format=1\nplatform=macos-arm64\nabi=10\nsize=32\nsha256=${manifest().sha256}\n" +
        "archiveKey=${"a".repeat(64)}\narchiveSha256=${"b".repeat(64)}\n")
    private fun privateRoot(block: (Path) -> Unit) {
        assumeTrue(System.getProperty("os.name") == "Mac OS X")
        val root = Files.createTempDirectory("tinyasr-runtime-test-").toRealPath()
        try { block(root) } finally {
            assertEquals(0, Files.list(root).use { it.count() })
            Files.delete(root)
        }
    }

    @Test fun selectsJvmArchitectureNotPhysicalHost() {
        assertEquals("macos-arm64", jvmRuntimePlatform("Mac OS X", "aarch64"))
        assertEquals("macos-arm64", jvmRuntimePlatform("Mac OS X", "arm64"))
        for ((os, arch) in listOf("Mac OS X" to "x86_64", "Linux" to "aarch64", "Windows 11" to "amd64")) {
            assertEquals(TransportFailureKind.UNSUPPORTED, assertFailsWith<TransportFailure> { jvmRuntimePlatform(os, arch) }.kind)
        }
    }

    @Test fun manifestIsStrictBoundedAndVersioned() {
        val good = encoded()
        assertEquals(manifest(), RuntimeManifest.parse(good.encodeToByteArray(), "macos-arm64"))
        for (bad in listOf(good.replace("abi=10", "abi=11"), good.replace("size=32","size=032"),
            good.replace("size=32","size=999999999"), good.replace("format=1","format=1\nformat=1"),
            good.replace("platform=macos-arm64","platform=linux-x64"), good.replace("sha256=", "sha256=x"),
            good.replace("archiveKey=", "archiveKey=\u0000"), good+"extra=1\n", good.trimEnd())) {
            assertFailsWith<IllegalArgumentException> { RuntimeManifest.parse(bad.encodeToByteArray(), "macos-arm64") }
        }
    }

    @Test fun validatesBytesAndPrivatePermissionsThenCleans() = privateRoot { root ->
        RuntimeExtraction.extract(root, manifest(), header.inputStream()).use {
            assertEquals(root, it.library.parent.parent)
            assertContentEquals(header, Files.readAllBytes(it.library))
            assertEquals("rwx------", PosixFilePermissions.toString(Files.getPosixFilePermissions(it.library.parent)))
            assertEquals("rw-------", PosixFilePermissions.toString(Files.getPosixFilePermissions(it.library)))
        }
        for (bad in listOf(header.copyOf(31), header.copyOf(33), header.copyOf().also { it[7] = 2 })) {
            assertFailsWith<IllegalArgumentException> { RuntimeExtraction.extract(root, manifest(), bad.inputStream()) }
            assertEquals(0, Files.list(root).use { it.count() })
        }
        val wrong = header.copyOf().also { it[4] = 7 }
        assertFailsWith<IllegalArgumentException> { RuntimeExtraction.extract(root, manifest(wrong), wrong.inputStream()) }
        val symlink = root.resolve("link")
        Files.createSymbolicLink(symlink, root)
        try { assertFailsWith<IllegalArgumentException> { RuntimeExtraction.extract(symlink, manifest(), header.inputStream()) } }
        finally { Files.delete(symlink) }
    }

    @Test fun rejectsNonstickyWritableRootAndAncestorWithoutOpeningInput() = privateRoot { root ->
        val unsafe = Files.createDirectory(root.resolve("unsafe"))
        val nested = Files.createDirectory(unsafe.resolve("private"),
            PosixFilePermissions.asFileAttribute(PosixFilePermissions.fromString("rwx------")))
        Files.setAttribute(unsafe, "unix:mode", 0x1ff)
        try {
            for (candidate in listOf(unsafe, nested)) {
                val source = object : java.io.InputStream() {
                    override fun read(): Int = error("untrusted directory reached input")
                }
                assertFailsWith<IllegalArgumentException> { RuntimeExtraction.extract(candidate, manifest(), source) }
                assertEquals(if (candidate == unsafe) 1L else 0L, Files.list(candidate).use { it.count() })
            }
        } finally {
            Files.setAttribute(unsafe, "unix:mode", 0x1c0)
            Files.delete(nested)
            Files.delete(unsafe)
        }
    }

    @Test fun acceptsTrustedStickyAndPrivateAncestry() = privateRoot { root ->
        val sticky = Files.createDirectory(root.resolve("sticky"))
        Files.setAttribute(sticky, "unix:mode", 0x3ff)
        try {
            RuntimeExtraction.extract(sticky, manifest(), header.inputStream()).use {
                assertEquals(sticky, it.library.parent.parent)
            }
            // Actual root-owned sticky system temp, never alter its mode.
            RuntimeExtraction.extract(Path.of("/private/tmp"), manifest(), header.inputStream()).use {
                assertEquals(Path.of("/private/tmp"), it.library.parent.parent)
            }
        } finally { Files.delete(sticky) }
    }

    @Test fun simultaneousExtractionNeverSharesOrOverwritesFiles() = privateRoot { root ->
        val pool = Executors.newFixedThreadPool(4)
        try {
            val paths = pool.invokeAll(List(12) {
                Callable { RuntimeExtraction.extract(root, manifest(), header.inputStream()) }
            }).map { it.get() }
            try {
                assertEquals(12, paths.map { it.library }.toSet().size)
                paths.forEach { assertContentEquals(header, Files.readAllBytes(it.library)) }
            } finally { paths.forEach { it.close() } }
        } finally { pool.shutdownNow() }
    }
}
