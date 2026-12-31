package io.github.ictimon.tinyasr.internal.jni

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
import io.github.ictimon.tinyasr.internal.transport.TransportFailure
import io.github.ictimon.tinyasr.internal.transport.TransportFailureKind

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
        assertEquals(JvmRuntimePlatform.MACOS_ARM64, jvmRuntimePlatform("Mac OS X", "aarch64"))
        assertEquals(JvmRuntimePlatform.MACOS_ARM64, jvmRuntimePlatform("Mac OS X", "arm64"))
        assertEquals(JvmRuntimePlatform.LINUX_X64, jvmRuntimePlatform("Linux", "amd64"))
        assertEquals(JvmRuntimePlatform.LINUX_X64, jvmRuntimePlatform("Linux", "x86_64"))
        assertEquals(JvmRuntimePlatform.LINUX_ARM64, jvmRuntimePlatform("Linux", "aarch64"))
        assertEquals(JvmRuntimePlatform.WINDOWS_X64, jvmRuntimePlatform("Windows 11", "amd64"))
        for ((os, arch) in listOf("Mac OS X" to "x86_64", "Linux" to "x86",
            "Windows 11" to "aarch64", "FreeBSD" to "amd64")) {
            assertEquals(TransportFailureKind.UNSUPPORTED, assertFailsWith<TransportFailure> { jvmRuntimePlatform(os, arch) }.kind)
        }
    }

    @Test fun exactRuntimeResourcesNeverFallbackToAnotherPlatform() {
        val mac = JvmRuntimePlatform.MACOS_ARM64
        val linux = JvmRuntimePlatform.LINUX_X64
        val macPair = listOf("tinyasr/runtime/macos-arm64/manifest.txt", "tinyasr/runtime/macos-arm64/libtinyasr-jni.dylib")
        val linuxPair = listOf("tinyasr/runtime/linux-x64/manifest.txt", "tinyasr/runtime/linux-x64/libtinyasr-jni.so")
        requireRuntimeEntries(mac, macPair)
        requireRuntimeEntries(linux, linuxPair)
        assertEquals(TransportFailureKind.UNSUPPORTED, assertFailsWith<TransportFailure> {
            requireRuntimeEntries(linux, macPair)
        }.kind)
        assertFailsWith<IllegalArgumentException> { requireRuntimeEntries(linux, linuxPair + macPair) }
        assertFailsWith<IllegalArgumentException> { requireRuntimeEntries(linux, linuxPair + linuxPair.last()) }
        assertFailsWith<IllegalArgumentException> { requireRuntimeEntries(linux, listOf(linux.manifestName, linux.prefix + "../libtinyasr-jni.so")) }
        assertEquals("tinyasr/runtime/windows-x64/tinyasr-jni.dll", JvmRuntimePlatform.WINDOWS_X64.resourceName)
    }

    private fun elfHeader(machine: Int): ByteArray = ByteBuffer.allocate(64).order(ByteOrder.LITTLE_ENDIAN)
        .putInt(0, 0x464c457f).put(4, 2).put(5, 1).put(6, 1)
        .putShort(16, 3).putShort(18, machine.toShort()).putInt(20, 1).putShort(52, 64).array()

    @Test fun linuxElfIdentityRequiresExactMachineClassAndSharedType() {
        val x64 = JvmRuntimePlatform.LINUX_X64
        val arm64 = JvmRuntimePlatform.LINUX_ARM64
        validateRuntimeHeader(x64, elfHeader(62))
        validateRuntimeHeader(arm64, elfHeader(183))
        for (bad in listOf(elfHeader(183), header, elfHeader(62).copyOf(63),
            elfHeader(62).also { it[4] = 1 }, elfHeader(62).also { it[5] = 2 },
            elfHeader(62).also { it[16] = 2 }, elfHeader(62).also { it[20] = 0 },
            elfHeader(62).also { it[52] = 32 })) {
            assertFailsWith<IllegalArgumentException> { validateRuntimeHeader(x64, bad) }
        }
        assertFailsWith<IllegalArgumentException> { validateRuntimeHeader(arm64, elfHeader(62)) }
        assertFailsWith<IllegalArgumentException> { validateRuntimeHeader(JvmRuntimePlatform.WINDOWS_X64, elfHeader(62)) }
        validateRuntimeHeader(JvmRuntimePlatform.MACOS_ARM64, header)
        assertFailsWith<IllegalArgumentException> { validateRuntimeHeader(JvmRuntimePlatform.MACOS_ARM64, elfHeader(183)) }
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
