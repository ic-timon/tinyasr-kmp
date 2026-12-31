package tinyasr

import kotlinx.coroutines.test.runTest
import kotlin.test.*

/** Tests the transaction/manifest logic independently of platform SHA/filesystem. */
class ModelStoreTest {
    private fun checksum(bytes: ByteArray) =
        bytes.fold(0) { acc, b -> (acc * 31 + b.toInt()) and 0xffff }.toString(16).padStart(64, '0')
    private val abc = byteArrayOf(1, 2, 3)
    private fun manifest(revision: String = "r1") = ModelManifest(revision, listOf(LanguageCode("en")),
        listOf("asr", "vad").map { ModelFile(it, abc.size.toLong(), checksum(abc)) })

    private inner class MemoryFs : ModelFs {
        val directories = mutableSetOf("/store")
        val files = mutableMapOf<String, ByteArray>()
        var failWrite: String? = null
        override fun checkDirectory(path: String) {
            if (path !in directories) throw AsrException.ModelMissing("missing")
        }
        override fun createDirectory(path: String) {
            if (!directories.add(path)) throw AsrException.ModelUnavailable("exists")
        }
        override fun read(path: String): StoreReader {
            val data = files[path] ?: throw AsrException.ModelMissing("missing")
            return object : StoreReader {
                var pos = 0
                override fun read(buffer: ByteArray): Int {
                    if (pos == data.size) return -1
                    val n = minOf(buffer.size, data.size - pos)
                    data.copyInto(buffer, 0, pos, pos + n); pos += n
                    return n
                }
                override fun close() = Unit
            }
        }
        override fun writeNew(path: String): StoreWriter {
            if (path in files) throw AsrException.ModelUnavailable("exists")
            files[path] = byteArrayOf()
            return object : StoreWriter {
                override fun write(buffer: ByteArray, count: Int) {
                    if (path.endsWith(failWrite ?: "!none")) throw AsrException.ModelUnavailable("write failed")
                    files[path] = files.getValue(path) + buffer.copyOf(count)
                }
                override fun close() = Unit
            }
        }
        override fun removeFile(path: String) { assertNotNull(files.remove(path)) }
        override fun removeDirectory(path: String) { assertTrue(directories.remove(path)) }
        override fun sha256(): StoreDigest = object : StoreDigest {
            var bytes = byteArrayOf()
            override fun update(buffer: ByteArray, count: Int) { bytes += buffer.copyOf(count) }
            override fun finish() = checksum(bytes)
            override fun close() = Unit
        }
    }

    @Test fun manifestAndBytesSnapshotRejectUnsafeFields() = runTest {
        val languages = mutableListOf(LanguageCode("en"))
        val files = manifest().files.toMutableList()
        val manifest = ModelManifest("r1", languages, files)
        languages.clear(); files.clear()
        assertEquals(1, manifest.languages.size)
        assertEquals(2, manifest.files.size)
        assertFailsWith<AsrException.InvalidInput> { this@ModelStoreTest.manifest("../escape") }
        assertFailsWith<AsrException.InvalidInput> { ModelManifest("a", listOf(LanguageCode("en")), listOf(ModelFile("bad", 1, "a".repeat(64)))) }
        val fs = MemoryFs()
        val bytes = abc.copyOf()
        val input = ModelInput.Bytes(bytes)
        bytes.fill(0)
        val installed = ModelStore("/store", fs).install(manifest, mapOf("asr" to input, "vad" to input), "r1")
        assertContentEquals(abc, fs.files.getValue("/store/r1/asr.tzf"))
        assertEquals(manifest.files, installed.manifest.files)
    }

    @Test fun installOpenRejectMismatchCorruptionAndIncompleteWithoutClobber() = runTest {
        val fs = MemoryFs()
        val store = ModelStore("/store", fs)
        val m = manifest()
        val source = ModelInput.Bytes(abc)
        val inputs = mapOf("asr" to source, "vad" to source)
        assertFailsWith<AsrException.ModelRevisionMismatch> { store.install(m, inputs, "r2") }
        assertFailsWith<AsrException.InvalidInput> { store.install(m, mapOf("asr" to source), "r1") }
        assertEquals(setOf("/store"), fs.directories)
        fs.createDirectory("/store/r1")
        assertFailsWith<AsrException.ModelMissing> { store.open(m, "r1") }
        assertFailsWith<AsrException.ModelUnavailable> { store.install(m, inputs, "r1") }
        assertTrue("/store/r1" in fs.directories)
        fs.removeDirectory("/store/r1")
        store.install(m, inputs, "r1")
        assertEquals("r1", store.open(m, "r1").manifest.revision)
        assertFailsWith<AsrException.ModelUnavailable> { store.install(m, inputs, "r1") }
        val changed = ModelManifest("r1", listOf(LanguageCode("es")), m.files)
        assertFailsWith<AsrException.ModelRevisionMismatch> { store.open(changed, "r1") }
        fs.files["/store/r1/asr.tzf"] = byteArrayOf(9, 2, 3)
        assertFailsWith<AsrException.ModelCorrupt> { store.open(m, "r1") }
        fs.files.remove("/store/r1/asr.tzf")
        assertFailsWith<AsrException.ModelMissing> { store.open(m, "r1") }
    }

    @Test fun rollbackOnlyOwnedPathsAfterBadBytesOrWriteFailure() = runTest {
        val fs = MemoryFs()
        fs.files["/store/unrelated"] = byteArrayOf(77)
        val store = ModelStore("/store", fs)
        val m = manifest()
        val input = ModelInput.Bytes(abc)
        assertFailsWith<AsrException.ModelCorrupt> {
            store.install(m, mapOf("asr" to input, "vad" to ModelInput.Bytes(byteArrayOf(0))), "r1")
        }
        assertEquals(setOf("/store"), fs.directories)
        assertEquals(setOf("/store/unrelated"), fs.files.keys)
        fs.failWrite = "installed.manifest"
        assertFailsWith<AsrException.ModelUnavailable> {
            store.install(m, mapOf("asr" to input, "vad" to input), "r1")
        }
        assertEquals(setOf("/store"), fs.directories)
        assertEquals(setOf("/store/unrelated"), fs.files.keys)
    }
}
