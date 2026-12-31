package io.github.ictimon.tinyasr

import kotlinx.coroutines.*
import kotlinx.coroutines.flow.*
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

    @Test fun additionalSharedPackIsOptionalAndVerifiedAcrossLanguageOwners() = runTest {
        val fs = MemoryFs()
        val store = ModelStore("/store", fs)
        var reads = 0
        fun asset(role: ModelRole, name: String, byte: Byte) =
            PackAsset(role, name, 1, checksum(byteArrayOf(byte)))
        val source = ModelSource { f -> flow {
            reads++
            emit(byteArrayOf(f.name.toInt().toByte()))
        } }
        val common = ModelPack("shared-common", assets = listOf(asset(ModelRole.VAD,"1",1),
            asset(ModelRole.LID,"2",2)), source = source)
        val en = ModelPack("en-root",listOf(LanguageCode("en")),listOf(asset(ModelRole.ASR,"3",3)),listOf(common),source=source)
        val zh = ModelPack("zh-root",listOf(LanguageCode("zh-Hans")),listOf(asset(ModelRole.ASR,"4",4)),listOf(common),source=source)
        val para = ModelPack("opt-para", assets=listOf(asset(ModelRole.PARAGRAPH,"5",5)),source=source)
        val plain=ModelSet.auto(en,zh)
        val selected=ModelSet.auto(en,zh,shared=listOf(para))
        assertEquals(plain.resolved.map{it.revision},selected.resolved.map{it.revision})
        for ((before,after) in plain.resolved.zip(selected.resolved)) {
            assertTrue(before.assets.none { it.role==ModelRole.PARAGRAPH })
            assertEquals(para.assets.single(),after.assets.single{it.role==ModelRole.PARAGRAPH})
            assertTrue("opt-para" in after.graph)
            for (binding in before.bindings) assertContentEquals(binding.marker,after.bindings.single{it.revision==binding.revision}.marker)
        }
        val defaults=store.install(plain)
        assertEquals(4,reads)
        val opted=store.install(selected)
        assertEquals(5,reads)
        val configs=opted.packs.map{store.config(it.manifest,it.shared)}
        assertEquals(configs[0].models.single{it.id=="paragraph"},configs[1].models.single{it.id=="paragraph"})
        assertTrue(defaults.packs.all{store.config(it.manifest,it.shared).models.none{it.id=="paragraph"}})
        store.install(plain);store.install(selected);assertEquals(5,reads)
        assertFailsWith<AsrException.InvalidInput>{ModelSet.auto(en,zh,shared=listOf(en))}
        assertFailsWith<AsrException.InvalidInput>{ModelSet.auto(en,zh,shared=listOf(para,para))}
        val conflicting=ModelPack("other-para",assets=listOf(asset(ModelRole.PARAGRAPH,"6",6)),source=source)
        assertFailsWith<AsrException.ModelRevisionMismatch>{ModelSet.auto(en,zh,shared=listOf(para,conflicting))}
        val rebound=ModelPack("opt-para",assets=conflicting.assets,source=source)
        assertFailsWith<AsrException.ModelRevisionMismatch>{store.install(ModelSet.auto(en,zh,shared=listOf(rebound)))}
    }

    @Test fun composedPacksShareVerifiedContentAndFailClosed() = runTest {
        val fs = MemoryFs()
        val store = ModelStore("/store", fs)
        val a = byteArrayOf(1)
        val v = byteArrayOf(2)
        val l = byteArrayOf(3)
        val b = byteArrayOf(4)
        fun asset(role: ModelRole, name: String, bytes: ByteArray) =
            PackAsset(role, name, bytes.size.toLong(), checksum(bytes))
        var reads = 0
        val source = ModelSource { f -> flow {
            reads++
            emit(mapOf("a" to a, "b" to b, "v" to v, "l" to l).getValue(f.name))
        } }
        val common = ModelPack("common", assets = listOf(asset(ModelRole.VAD, "v", v),
            asset(ModelRole.LID, "l", l)), source = source)
        fun pack(revision: String, code: String, bytes: ByteArray) = ModelPack(revision,
            listOf(LanguageCode(code)), listOf(asset(ModelRole.ASR, revision, bytes)),
            listOf(common), source = source)
        val en = pack("a", "en", a)
        val zh = pack("b", "zh-Hans", b)
        assertFailsWith<AsrException.InvalidInput> { ModelSet.auto(en, en) }
        assertFailsWith<AsrException.ModelMissing> {
            ModelSet.auto(ModelPack("missing", listOf(LanguageCode("en")), en.assets))
        }
        val set = ModelSet.auto(en, zh)
        val installed = store.install(set)
        assertEquals(4, reads)
        assertEquals(4, fs.files.keys.count { it.endsWith("/content") })
        val configs = installed.packs.map { store.config(it.manifest, it.shared) }
        assertEquals(configs[0].models.single { it.id == "vad" }, configs[1].models.single { it.id == "vad" })
        assertEquals(1, configs.count { config -> config.models.any { it.id == "lid" } })
        store.install(set)
        assertEquals(4, reads)
        store.install(ModelSet.auto(zh, en)) // detector owner independent of persisted pack identity
        assertFailsWith<AsrException.ModelRevisionMismatch> { store.install(ModelSet.auto(pack("a", "en", b), zh)) }
        val replacement = ModelPack("common", assets = listOf(asset(ModelRole.VAD, "different", b),
            asset(ModelRole.LID, "l", l)), source = source)
        val newPack = ModelPack("new", listOf(LanguageCode("yue")), en.assets, listOf(replacement), source = source)
        assertFailsWith<AsrException.ModelRevisionMismatch> { store.install(ModelSet.auto(newPack)) }
        val failedFs = MemoryFs()
        val failedStore = ModelStore("/store", failedFs)
        assertFailsWith<AsrException.ModelUnavailable> {
            failedStore.install(set, ModelSource { asset ->
                if (asset.name == "b") error("source unavailable")
                source.open(asset)
            })
        }
        assertTrue(failedFs.files.keys.none { it.contains(".tinyasr-packs-v1") })
        failedStore.install(set)
        assertEquals(4, failedFs.files.keys.count { it.endsWith("/content") })
        fs.files[configs[0].models.single { it.id == "vad" }.location] = byteArrayOf(0)
        assertFailsWith<AsrException.ModelCorrupt> { store.install(set) }
        assertFailsWith<AsrException.ModelCorrupt> { store.config(installed.packs[0].manifest, installed.packs[0].shared) }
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

    private val gzip = "1f8b08000000000002ff4b4c4a0600c241243503000000"
        .chunked(2).map { it.toInt(16).toByte() }.toByteArray()
    private val text = "abc".encodeToByteArray()
    // Fake DEFLATE only, for common transaction/framing tests. Actual JVM
    // Inflater and Native zlib are separately exercised by public consumers.
    private fun decoder() = object : RawInflater {
        override fun step(input: ByteArray, offset: Int, count: Int, output: ByteArray): InflateStep {
            assertTrue(count >= 5)
            assertContentEquals(gzip.copyOfRange(10, 15), input.copyOfRange(offset, offset + 5))
            text.copyInto(output)
            return InflateStep(5, 3, true)
        }
        override fun close() = Unit
    }
    private fun download(revision: String, compressed: ByteArray = gzip, sourceSuffix: String = ""): ModelDownload {
        val m = ModelManifest(revision, listOf(LanguageCode("en")), listOf("asr", "vad").map {
            ModelFile(it, 3, checksum(text))
        })
        return ModelDownload(m, m.files.map {
            CompressedModelFile(it.role, "https://fixture.invalid/${it.role}$sourceSuffix", compressed.size.toLong(), checksum(compressed))
        })
    }

    @Test fun identicalDownloadsDeduplicatedAndConflictRejected() = runTest {
        val fs = MemoryFs()
        val store = ModelStore("/store", fs, ::decoder)
        val request = download("compressed")
        val entered = CompletableDeferred<Unit>()
        val resume = CompletableDeferred<Unit>()
        var calls = 0
        val fetcher = ModelFetcher {
            flow {
                calls++
                if (calls == 1) { entered.complete(Unit); resume.await() }
                for (byte in gzip) emit(byteArrayOf(byte))
            }
        }
        val first = async { store.download(request, fetcher, "compressed") }
        entered.await()
        val second = async(start = CoroutineStart.UNDISPATCHED) { store.download(request, fetcher, "compressed") }
        assertFalse(second.isCompleted)
        assertFailsWith<AsrException.ModelRevisionMismatch> {
            store.download(download("compressed", sourceSuffix = "-other"), fetcher, "compressed")
        }
        resume.complete(Unit)
        first.await(); second.await()
        assertEquals(2, calls)
        val offline = ModelFetcher { error("cache hit must not fetch") }
        store.download(request, offline, "compressed")
        assertFailsWith<AsrException.ModelRevisionMismatch> {
            store.download(download("compressed", sourceSuffix = "-other"), offline, "compressed")
        }
        assertContentEquals(text, fs.files.getValue("/store/compressed/asr.tzf"))
        assertTrue(fs.files.keys.none { it.endsWith(".part") })
    }

    @Test fun downloadFailuresAndCancelledWaiterRetryDoNotDamagePriorCache() = runTest {
        val fs = MemoryFs()
        val store = ModelStore("/store", fs, ::decoder)
        val good = ModelFetcher { flowOf(gzip) }
        val prior = download("prior")
        store.download(prior, good, "prior")
        val original = fs.files.mapValues { it.value.copyOf() }
        val request = download("retry")
        fun intact() {
            assertEquals(original.keys, fs.files.keys)
            for ((path, value) in original) assertContentEquals(value, fs.files.getValue(path))
            assertTrue(fs.directories.none { it.startsWith("/store/retry") })
        }
        assertFailsWith<AsrException.ModelUnavailable> {
            store.download(request, ModelFetcher { flow { emit(gzip.copyOfRange(0, 2)); error("offline") } }, "retry")
        }
        intact()
        assertFailsWith<AsrException.ModelCorrupt> {
            store.download(request, ModelFetcher { flowOf(gzip.copyOfRange(0, 2)) }, "retry")
        }
        intact()
        assertFailsWith<AsrException.ModelCorrupt> {
            store.download(request, ModelFetcher { flowOf(gzip.copyOf().also { it[3] = 1 }) }, "retry")
        }
        intact()
        fs.failWrite = "asr.tzf"
        assertFailsWith<AsrException.ModelUnavailable> { store.download(request, good, "retry") }
        intact()
        fs.failWrite = null
        val entered = CompletableDeferred<Unit>()
        val cancelled = launch {
            store.download(request, ModelFetcher { flow {
                emit(gzip.copyOfRange(0, 2))
                entered.complete(Unit)
                awaitCancellation()
            } }, "retry")
        }
        entered.await()
        val waiting = async(start = CoroutineStart.UNDISPATCHED) { store.download(request, good, "retry") }
        assertFalse(waiting.isCompleted)
        cancelled.cancelAndJoin()
        waiting.await()
        assertContentEquals(text, fs.files.getValue("/store/retry/asr.tzf"))
        for ((path, value) in original) assertContentEquals(value, fs.files.getValue(path))
    }

    @Test fun validCompressedPinDoesNotPermitBadGzipEnvelope() = runTest {
        val variants = listOf(gzip.copyOf(gzip.size - 1), gzip.copyOf().also { it[15] = 0 },
            gzip + byteArrayOf(1), gzip + gzip)
        for ((i, bytes) in variants.withIndex()) {
            val fs = MemoryFs()
            val store = ModelStore("/store", fs, ::decoder)
            val request = download("invalid$i", bytes)
            assertFailsWith<AsrException.ModelCorrupt> {
                store.download(request, ModelFetcher { flowOf(bytes) }, request.manifest.revision)
            }
            assertTrue(fs.files.isEmpty())
            assertEquals(setOf("/store"), fs.directories)
        }
    }


    @OptIn(InternalCoroutinesApi::class)
    @Test fun swallowedInvalidFetchCallbackCannotCommit() = runTest {
        val fs = MemoryFs()
        val store = ModelStore("/store", fs, ::decoder)
        val request = download("swallowed")
        val broken = ModelFetcher {
            object : Flow<ByteArray> {
                override suspend fun collect(collector: FlowCollector<ByteArray>) {
                    // Deliberately violates the Flow contract by swallowing a
                    // downstream failure and trying to continue.
                    runCatching { collector.emit(byteArrayOf()) }
                    runCatching { collector.emit(gzip) }
                }
            }
        }
        assertFailsWith<AsrException.ModelCorrupt> {
            store.download(request, broken, request.manifest.revision)
        }
        assertTrue(fs.files.isEmpty())
        assertEquals(setOf("/store"), fs.directories)
        store.download(request, ModelFetcher { flowOf(gzip) }, request.manifest.revision)
    }


    @Test fun downloadedReceiptCannotBeChangedOrRemovedIntoOfflineCacheHit() = runTest {
        val fs = MemoryFs()
        val store = ModelStore("/store", fs, ::decoder)
        val request = download("origin")
        val changed = download("origin", sourceSuffix = "-changed")
        val offline = ModelFetcher { error("must not fetch") }
        store.download(request, ModelFetcher { flowOf(gzip) }, "origin")
        val path = "/store/origin/download.manifest"
        val original = fs.files.getValue(path).copyOf()
        fs.files[path] = original.copyOf().also { it[0] = 0 }
        assertFailsWith<AsrException.ModelCorrupt> { store.open(request.manifest, "origin") }
        assertFailsWith<AsrException.ModelCorrupt> { store.download(request, offline, "origin") }
        assertFailsWith<AsrException.ModelCorrupt> { store.download(changed, offline, "origin") }
        fs.files.remove(path)
        assertFailsWith<AsrException.ModelCorrupt> { store.open(request.manifest, "origin") }
        assertFailsWith<AsrException.ModelCorrupt> { store.download(request, offline, "origin") }
        assertFailsWith<AsrException.ModelCorrupt> { store.download(changed, offline, "origin") }
        assertFalse(path in fs.files)

        val genuine = download("offline")
        store.install(genuine.manifest, mapOf("asr" to ModelInput.Bytes(text), "vad" to ModelInput.Bytes(text)), "offline")
        assertEquals("offline", store.open(genuine.manifest, "offline").manifest.revision)
        assertEquals("offline", store.download(genuine, offline, "offline").manifest.revision)
        assertFalse("/store/offline/download.manifest" in fs.files)
    }

}
