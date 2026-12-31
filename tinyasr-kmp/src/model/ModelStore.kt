package io.github.ictimon.tinyasr

import kotlinx.coroutines.*
import kotlinx.coroutines.flow.*
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlin.coroutines.AbstractCoroutineContextElement
import kotlin.coroutines.CoroutineContext

/** Provisional G3 manifest for a decoded local model pack, supplied by the host. */
data class ModelFile(val role: String, val sizeBytes: Long, val sha256: String)

class ModelManifest(
    val revision: String,
    languages: List<LanguageCode>,
    files: List<ModelFile>,
) {
    private val codes = languages.toList()
    private val records = files.toList()
    val languages: List<LanguageCode> get() = codes.toList()
    val files: List<ModelFile> get() = records.toList()

    init {
        if (revision.length !in 1..80 || !revision.first().isLetterOrDigit() ||
            revision.any { it !in 'a'..'z' && it !in 'A'..'Z' && it !in '0'..'9' && it != '-' && it != '_' && it != '.' })
            throw AsrException.InvalidInput("invalid model revision")
        if (codes.isEmpty() || codes.size > 4096 || codes.distinct().size != codes.size ||
            codes.any { c -> c.value.length !in 1..128 || c.value.any {
                it !in 'a'..'z' && it !in 'A'..'Z' && it !in '0'..'9' && it != '-' && it != '_'
            } }) throw AsrException.InvalidInput("invalid model language list")
        val roles = records.map { it.role }
        if (roles.distinct().size != roles.size || !roles.containsAll(listOf("asr", "vad")) ||
            roles.any { it !in ROLE_FILES } || records.any { it.sizeBytes <= 0 ||
                it.sha256.length != 64 || it.sha256.any { c -> c !in '0'..'9' && c !in 'a'..'f' } })
            throw AsrException.InvalidInput("invalid model file manifest")
    }

    internal fun marker(): ByteArray = buildString {
        append("tinyasr-model-store/1\n")
        append("revision=").append(revision).append('\n')
        append("languages=").append(codes.map { it.value }.sorted().joinToString(",")).append('\n')
        for (f in records.sortedBy { it.role }) {
            append(f.role).append('=').append(f.sizeBytes).append(':').append(f.sha256).append('\n')
        }
    }.encodeToByteArray()
}

sealed interface ModelInput {
    data class LocalFile(val path: String) : ModelInput
    class Bytes(bytes: ByteArray) : ModelInput {
        internal val snapshot = bytes.copyOf()
    }
}

class InstalledModel internal constructor(
    internal val store: ModelStore,
    val manifest: ModelManifest,
    internal val shared: ResolvedPack? = null,
)

internal val ROLE_FILES = mapOf("asr" to "asr.tzf", "vad" to "vad.onnx", "paragraph" to "paragraph.tpar", "lid" to "tinylid.bin")
private const val MARKER = "installed.manifest"
private const val READY = "ready"
private const val READY_DOWNLOAD = "ready-download"
private const val DOWNLOAD_RECEIPT = "download.manifest"
private const val BLOCK = 64 * 1024
private const val MAX_DOWNLOAD_RECEIPT = 8 * 1024
private const val MAX_ORIGIN_SUFFIX = 96

/**
 * Offline, host-chosen, existing private directory. Each revision is exclusive:
 * readers require the exact supplied manifest marker and all verified files.
 * No implicit download, overwrite or repair. I/O is synchronous on caller
 * context; callers can choose a suitable dispatcher.
 */
class ModelStore internal constructor(
    directory: String,
    private val fs: ModelFs,
    private val decoder: () -> RawInflater = ::rawInflater,
) {
    constructor(directory: String) : this(directory, modelFs())
    private val root = modelPath(directory).trimEnd('/')
    private class Flight(val model: ByteArray, val receipt: ByteArray) {
        val serial = Mutex()
        var users = 1
    }
    private class DownloadContext(val owners: List<ModelStore>) : AbstractCoroutineContextElement(Key) {
        companion object Key : CoroutineContext.Key<DownloadContext>
    }
    private val downloadGate = Mutex()
    private val flights = mutableMapOf<String, Flight>()

    init { fs.checkDirectory(root) }

    suspend fun install(
        manifest: ModelManifest,
        inputs: Map<String, ModelInput>,
        expectedRevision: String,
    ): InstalledModel {
        revision(manifest, expectedRevision)
        val sources = inputs.toMap()
        if (sources.keys != manifest.files.map { it.role }.toSet())
            throw AsrException.InvalidInput("model inputs must match manifest roles")
        // Validate all paths before reserving a destination.
        sources.values.filterIsInstance<ModelInput.LocalFile>().forEach { modelPath(it.path) }
        return transaction(manifest) { file, dir, owned ->
            val out = "$dir/${ROLE_FILES.getValue(file.role)}"
            val input = sources.getValue(file.role)
            fs.writeNew(out).use { writer ->
                owned.add(out)
                when (input) {
                    is ModelInput.Bytes -> verify(file, BytesReader(input.snapshot), writer)
                    is ModelInput.LocalFile -> fs.read(modelPath(input.path)).use { verify(file, it, writer) }
                }
            }
        }
    }

    /**
     * Explicit optional fetch and committed local cache. For this
     * store instance, same-revision identical requests wait for one install,
     * then verify and reuse. Different in-flight manifests conflict.
     */
    suspend fun download(
        download: ModelDownload,
        fetcher: ModelFetcher,
        expectedRevision: String,
    ): InstalledModel {
        val ancestry = currentCoroutineContext()[DownloadContext]?.owners.orEmpty()
        if (ancestry.any { it === this }) throw AsrException.Protocol("recursive model download")
        val manifest = download.manifest
        revision(manifest, expectedRevision)
        val model = manifest.marker()
        val receipt = download.receipt()
        val key = manifest.revision
        val flight = downloadGate.withLock {
            val active = flights[key]
            if (active == null) Flight(model, receipt).also { flights[key] = it }
            else {
                if (!active.model.contentEquals(model) || !active.receipt.contentEquals(receipt))
                    throw AsrException.ModelRevisionMismatch("concurrent model download manifest differs")
                active.users++
                active
            }
        }
        try {
            return flight.serial.withLock {
                withContext(DownloadContext(ancestry + this@ModelStore)) {
                    currentCoroutineContext().ensureActive()
                    fs.checkDirectory(root)
                    val dir = revisionPath(manifest)
                    val exists = try { fs.checkDirectory(dir); true }
                    catch (_: AsrException.ModelMissing) { false }
                    if (exists) {
                        // Incomplete/corrupt revisions are never silently repaired.
                        val sourceReceipt = verifyInstalled(manifest)
                        // A genuine ordinary offline install can satisfy the
                        // decoded content without compressed-source provenance.
                        // Downloaded installs must retain their bound receipt.
                        if (sourceReceipt != null && !sourceReceipt.contentEquals(receipt))
                            throw AsrException.ModelRevisionMismatch("installed model source manifest differs")
                        InstalledModel(this@ModelStore, manifest)
                    } else {
                        val records = download.files.associateBy { it.role }
                        transaction(manifest, receipt) { file, dest, owned ->
                            val pinned = records.getValue(file.role)
                            val temp = "$dest/${file.role}.gz.part"
                            fs.writeNew(temp).use { writer ->
                                owned.add(temp)
                                fetchCompressed(pinned, fetcher, writer)
                            }
                            // Check actual written compressed bytes, then decode
                            // through the bounded reader and shared decoded check.
                            val compressed = ModelFile(file.role, pinned.sizeBytes, pinned.sha256)
                            fs.read(temp).use { verify(compressed, it) }
                            val out = "$dest/${ROLE_FILES.getValue(file.role)}"
                            fs.writeNew(out).use { writer ->
                                owned.add(out)
                                fs.read(temp).use { input ->
                                    GzipReader(input, decoder()).use { decoded -> verify(file, decoded, writer) }
                                }
                            }
                            fs.removeFile(temp)
                            owned.remove(temp)
                        }
                    }
                }
            }
        } finally {
            withContext(NonCancellable) {
                downloadGate.withLock {
                    flight.users--
                    if (flight.users == 0) flights.remove(key)
                }
            }
        }
    }

    private suspend fun fetchCompressed(file: CompressedModelFile, fetcher: ModelFetcher, writer: StoreWriter) {
        val chunks = try { fetcher.fetch(file.source) }
        catch (e: CancellationException) { throw e }
        catch (_: Exception) { throw AsrException.ModelUnavailable("model source fetch failed") }
        val owner = currentCoroutineContext().job
        val admission = Mutex()
        val fault = MutableStateFlow<Throwable?>(null)
        var stopped = false // guarded by admission
        fun poison(failure: Throwable): Throwable {
            fault.compareAndSet(null, failure)
            return checkNotNull(fault.value)
        }
        fs.sha256().use { digest ->
            var size = 0L
            try {
                chunks.collect { offered ->
                    // A host's broken custom Flow must not concurrently touch
                    // the file handle, digest or accounting.
                    if (!admission.tryLock())
                        throw poison(AsrException.Protocol("concurrent model fetch emission"))
                    try {
                        if (stopped) throw AsrException.Protocol("model fetch collection ended")
                        owner.ensureActive()
                        currentCoroutineContext().ensureActive()
                        fault.value?.let { throw it }
                        if (offered.isEmpty() || offered.size > BLOCK || offered.size.toLong() > file.sizeBytes - size)
                            throw AsrException.ModelCorrupt("compressed model size or chunk differs")
                        val block = offered.copyOf()
                        digest.update(block, block.size)
                        writer.write(block, block.size)
                        size += block.size
                        owner.ensureActive()
                        currentCoroutineContext().ensureActive()
                        fault.value?.let { throw it }
                    } catch (failure: Throwable) {
                        throw poison(failure)
                    } finally {
                        admission.unlock()
                    }
                }
            } catch (cause: Throwable) {
                owner.ensureActive()
                if (cause is CancellationException || cause is Error) throw cause
                throw fault.value ?: AsrException.ModelUnavailable("model source fetch failed")
            } finally {
                // Wait for any admitted callback to return before closing
                // its digest/writer; later detached callbacks cannot enter.
                withContext(NonCancellable) { admission.withLock { stopped = true } }
            }
            owner.ensureActive()
            currentCoroutineContext().ensureActive()
            fault.value?.let { throw it } // even if a custom Flow swallowed it
            if (size != file.sizeBytes || digest.finish() != file.sha256)
                throw AsrException.ModelCorrupt("compressed model integrity differs")
        }
    }

    private suspend fun transaction(
        manifest: ModelManifest,
        receipt: ByteArray? = null,
        fill: suspend (ModelFile, String, MutableList<String>) -> Unit,
    ): InstalledModel {
        currentCoroutineContext().ensureActive()
        fs.checkDirectory(root)
        val dir = revisionPath(manifest)
        fs.createDirectory(dir)
        val owned = mutableListOf<String>()
        try {
            for (file in manifest.files) fill(file, dir, owned)
            // Re-read the written bytes, not only the input stream. A partial
            // write or failed close must not become a committed package.
            verifyFiles(dir, manifest)
            currentCoroutineContext().ensureActive()
            val marker = "$dir/$MARKER"
            fs.writeNew(marker).use { out ->
                owned.add(marker)
                val bytes = if (receipt == null) manifest.marker() else downloadMarker(manifest, receipt)
                out.write(bytes, bytes.size)
            }
            if (receipt != null) fs.writeNew("$dir/$DOWNLOAD_RECEIPT").use { out ->
                owned.add("$dir/$DOWNLOAD_RECEIPT")
                out.write(receipt, receipt.size)
            }
            val installed = InstalledModel(this, manifest)
            currentCoroutineContext().ensureActive()
            // Exclusive creation of a directory is the commit point. A reader
            // cannot observe a partly written commit marker.
            val ready = if (receipt == null) READY else READY_DOWNLOAD
            fs.createDirectory("$dir/$ready")
            return installed
        } catch (failure: Throwable) {
            for (path in owned.asReversed()) {
                try { fs.removeFile(path) } catch (cleanup: Throwable) {
                    if (failure !== cleanup) failure.addSuppressed(cleanup)
                }
            }
            try { fs.removeDirectory(dir) } catch (cleanup: Throwable) {
                if (failure !== cleanup) failure.addSuppressed(cleanup)
            }
            throw failure
        }
    }

    suspend fun open(manifest: ModelManifest, expectedRevision: String): InstalledModel {
        revision(manifest, expectedRevision)
        verifyInstalled(manifest)
        return InstalledModel(this, manifest)
    }

    internal suspend fun config(manifest: ModelManifest, shared: ResolvedPack? = null): TinyAsrConfig {
        if (shared == null) verifyInstalled(manifest)
        else {
            for (binding in shared.bindings) verifyPack(binding)
            for (file in shared.assets.map { it.file() }) verifyBlob(file)
        }
        return TinyAsrConfig(manifest.files.map { ModelAsset(it.role,
            if (shared != null) blobPath(it) else "${revisionPath(manifest)}/${ROLE_FILES.getValue(it.role)}") })
    }

    // A separate namespace avoids changing legacy revision semantics. Completed
    // blobs are immutable host-private content; a failed set may retain earlier
    // verified blobs for retry, never an incomplete successful pack.
    private val blobs get() = "$root/.tinyasr-blobs-v1"
    private fun blobDir(file: ModelFile) = "$blobs/${file.sha256}"
    private fun blobPath(file: ModelFile) = "${blobDir(file)}/content"
    private val packGate = Mutex()
    private val composed get() = "$root/.tinyasr-packs-v1"
    private fun packDir(pack: PackBinding) = "$composed/${pack.revision}"

    private fun verifyPack(pack: PackBinding) {
        fs.checkDirectory(composed)
        val dir = packDir(pack)
        fs.checkDirectory(dir)
        if (!directoryExists("$dir/ready"))
            throw AsrException.ModelCorrupt("incomplete composed model pack")
        fs.read("$dir/manifest").use { verifyReceipt(it, pack.marker) }
    }

    private suspend fun commitPack(pack: PackBinding) {
        val dir = packDir(pack)
        if (directoryExists(dir)) { verifyPack(pack); return }
        fs.createDirectory(dir)
        var owned = false
        try {
            fs.writeNew("$dir/manifest").use {
                owned = true
                val bytes = pack.marker
                it.write(bytes, bytes.size)
            }
            fs.read("$dir/manifest").use { verifyReceipt(it, pack.marker) }
            currentCoroutineContext().ensureActive()
            fs.createDirectory("$dir/ready")
        } catch (failure: Throwable) {
            if (owned) try { fs.removeFile("$dir/manifest") }
            catch (cleanup: Throwable) { if (cleanup !== failure) failure.addSuppressed(cleanup) }
            try { fs.removeDirectory(dir) }
            catch (cleanup: Throwable) { if (cleanup !== failure) failure.addSuppressed(cleanup) }
            throw failure
        }
    }

    suspend fun install(set: ModelSet, source: ModelSource? = null): InstalledModelSet {
        val ancestry = currentCoroutineContext()[DownloadContext]?.owners.orEmpty()
        if (ancestry.any { it === this }) throw AsrException.Protocol("recursive model install")
        val assets = set.resolved.flatMap { it.assets }.distinct()
        val sources = assets.associateWith { source ?: set.sources[it]
            ?: throw AsrException.ModelMissing("model asset source missing") }
        // Validate all resolved manifests before touching disk.
        val manifests = set.resolved.mapIndexed { i, p ->
            ModelManifest(p.revision, p.languages, p.assets.filter { i == 0 || it.role != ModelRole.LID }.map { it.file() })
        }
        return packGate.withLock {
            withContext(DownloadContext(ancestry + this@ModelStore)) {
                fs.checkDirectory(root)
                if (!directoryExists(blobs)) fs.createDirectory(blobs)
                if (!directoryExists(composed)) fs.createDirectory(composed)
                val bindings = set.resolved.flatMap { it.bindings }.distinctBy { it.revision }
                for (pack in bindings) if (directoryExists(packDir(pack))) verifyPack(pack)
                for (asset in assets) {
                    val file = asset.file()
                    if (directoryExists(blobDir(file))) verifyBlob(file)
                    else installBlob(asset, sources.getValue(asset))
                }
                for (pack in bindings) commitPack(pack)
                InstalledModelSet(manifests.mapIndexed { i, manifest ->
                    InstalledModel(this@ModelStore, manifest, shared = set.resolved[i])
                })
            }
        }
    }

    private suspend fun verifyBlob(file: ModelFile) {
        fs.checkDirectory(blobs)
        fs.checkDirectory(blobDir(file))
        if (!directoryExists("${blobDir(file)}/ready"))
            throw AsrException.ModelCorrupt("incomplete shared model asset")
        fs.read(blobPath(file)).use { verify(file, it) }
    }

    private suspend fun installBlob(asset: PackAsset, source: ModelSource) {
        val file = asset.file()
        val dir = blobDir(file)
        fs.createDirectory(dir)
        val owned = mutableListOf<String>()
        try {
            val path = blobPath(file)
            val encoded = asset.gzip
            val incoming = if (encoded == null) path else "$dir/compressed.part"
            fs.writeNew(incoming).use { writer ->
                owned.add(incoming)
                // Reuse the bounded/cancellation-safe existing stream receiver;
                // the source name is explicit, not interpreted as a URL.
                fetchCompressed(CompressedModelFile(file.role, asset.name,
                    encoded?.sizeBytes ?: file.sizeBytes, encoded?.sha256 ?: file.sha256),
                    ModelFetcher { source.open(asset) }, writer)
            }
            if (encoded != null) {
                fs.read(incoming).use { verify(ModelFile(file.role, encoded.sizeBytes, encoded.sha256), it) }
                fs.writeNew(path).use { writer ->
                    owned.add(path)
                    fs.read(incoming).use { input ->
                        GzipReader(input, decoder()).use { decoded -> verify(file, decoded, writer) }
                    }
                }
                fs.removeFile(incoming)
                owned.remove(incoming)
            }
            fs.read(path).use { verify(file, it) }
            currentCoroutineContext().ensureActive()
            fs.createDirectory("$dir/ready")
        } catch (failure: Throwable) {
            for (path in owned.asReversed()) try { fs.removeFile(path) }
            catch (cleanup: Throwable) { if (cleanup !== failure) failure.addSuppressed(cleanup) }
            try { fs.removeDirectory(dir) }
            catch (cleanup: Throwable) { if (cleanup !== failure) failure.addSuppressed(cleanup) }
            throw failure
        }
    }

    private fun revisionPath(manifest: ModelManifest) = "$root/${manifest.revision}"

    private fun digest(bytes: ByteArray): String = fs.sha256().use {
        it.update(bytes, bytes.size)
        it.finish()
    }

    private fun downloadMarker(manifest: ModelManifest, receipt: ByteArray): ByteArray =
        manifest.marker() + "download=${receipt.size}:${digest(receipt)}\n".encodeToByteArray()

    private fun directoryExists(path: String): Boolean =
        try { fs.checkDirectory(path); true }
        catch (_: AsrException.ModelMissing) { false }

    private fun sourceReceipt(path: String): StoreReader? =
        try { fs.read(path) }
        catch (_: AsrException.ModelMissing) { null }

    // Bounded read, never allocate from untrusted file length.
    private fun readBounded(input: StoreReader, max: Int): ByteArray {
        val output = ByteArray(max)
        val chunk = ByteArray(minOf(BLOCK, max))
        var offset = 0
        while (true) {
            val n = input.read(chunk)
            if (n == -1) return output.copyOf(offset)
            if (n <= 0 || n > chunk.size || n > max - offset)
                throw AsrException.ModelCorrupt("installed model receipt exceeds allowed size")
            chunk.copyInto(output, offset, 0, n)
            offset += n
        }
    }

    private fun verifyDownloadedReceipt(dir: String, manifest: ModelManifest): ByteArray {
        val base = manifest.marker()
        val marker = try { fs.read("$dir/$MARKER").use { readBounded(it, base.size + MAX_ORIGIN_SUFFIX) } }
        catch (_: AsrException.ModelMissing) { throw AsrException.ModelCorrupt("downloaded model marker missing") }
        if (marker.size < base.size || !marker.copyOfRange(0, base.size).contentEquals(base))
            throw AsrException.ModelRevisionMismatch("installed model manifest differs")
        if (marker.size == base.size) throw AsrException.ModelCorrupt("downloaded model origin binding missing")
        val tail = try { marker.copyOfRange(base.size, marker.size).decodeToString(throwOnInvalidSequence = true) }
        catch (_: CharacterCodingException) { throw AsrException.ModelCorrupt("invalid downloaded model marker") }
        // The origin suffix is exactly one decimal size and lowercase SHA256.
        val match = Regex("download=([1-9][0-9]{0,3}):([a-f0-9]{64})\n").matchEntire(tail)
            ?: throw AsrException.ModelCorrupt("invalid downloaded model marker")
        val count = match.groupValues[1].toInt()
        if (count !in 1..MAX_DOWNLOAD_RECEIPT)
            throw AsrException.ModelCorrupt("invalid downloaded model receipt size")
        val receipt = sourceReceipt("$dir/$DOWNLOAD_RECEIPT")?.use { readBounded(it, count) }
            ?: throw AsrException.ModelCorrupt("downloaded model source receipt missing")
        if (receipt.size != count || digest(receipt) != match.groupValues[2])
            throw AsrException.ModelCorrupt("downloaded model source receipt differs")
        return receipt
    }

    /** Returns verified compressed-source receipt only for downloaded origin. */
    private suspend fun verifyInstalled(manifest: ModelManifest): ByteArray? {
        currentCoroutineContext().ensureActive()
        fs.checkDirectory(root)
        val dir = revisionPath(manifest)
        fs.checkDirectory(dir)
        val offline = directoryExists("$dir/$READY")
        val downloaded = directoryExists("$dir/$READY_DOWNLOAD")
        if (!offline && !downloaded) throw AsrException.ModelMissing("model revision incomplete")
        if (offline && downloaded) throw AsrException.ModelCorrupt("conflicting model commit markers")
        val receipt = if (downloaded) verifyDownloadedReceipt(dir, manifest)
        else {
            fs.read("$dir/$MARKER").use { verifyReceipt(it, manifest.marker()) }
            sourceReceipt("$dir/$DOWNLOAD_RECEIPT")?.use {
                throw AsrException.ModelCorrupt("offline model has unexpected source receipt")
            }
            null
        }
        verifyFiles(dir, manifest)
        return receipt
    }

    private fun verifyReceipt(input: StoreReader, marker: ByteArray) {
        val actual = ByteArray(marker.size)
        var offset = 0
        val chunk = ByteArray(minOf(BLOCK, marker.size))
        while (offset < marker.size) {
            val n = input.read(chunk)
            if (n <= 0 || n > marker.size - offset)
                throw AsrException.ModelRevisionMismatch("installed model manifest differs")
            chunk.copyInto(actual, offset, 0, n)
            offset += n
        }
        if (input.read(chunk) != -1 || !actual.contentEquals(marker))
            throw AsrException.ModelRevisionMismatch("installed model manifest differs")
    }

    private suspend fun verifyFiles(dir: String, manifest: ModelManifest) {
        for (file in manifest.files) fs.read("$dir/${ROLE_FILES.getValue(file.role)}").use { verify(file, it) }
    }

    private suspend fun verify(file: ModelFile, input: StoreReader, output: StoreWriter? = null) {
        fs.sha256().use { digest ->
            val block = ByteArray(BLOCK)
            var size = 0L
            while (true) {
                currentCoroutineContext().ensureActive()
                val n = input.read(block)
                if (n == -1) break
                if (n <= 0 || n > block.size || n.toLong() > file.sizeBytes - size)
                    throw AsrException.ModelCorrupt("model file size differs: ${file.role}")
                digest.update(block, n)
                output?.write(block, n)
                size += n
            }
            if (size != file.sizeBytes || digest.finish() != file.sha256)
                throw AsrException.ModelCorrupt("model file integrity differs: ${file.role}")
        }
    }
}

private fun revision(manifest: ModelManifest, expected: String) {
    if (manifest.revision != expected) throw AsrException.ModelRevisionMismatch("model revision differs")
}

internal fun modelPath(path: String): String {
    if (!path.startsWith('/') || path.trimEnd('/').isEmpty() || '\u0000' in path ||
        path.split('/').any { it == "." || it == ".." })
        throw AsrException.InvalidInput("absolute local path required")
    try { path.encodeToByteArray(throwOnInvalidSequence = true) }
    catch (_: CharacterCodingException) { throw AsrException.InvalidInput("invalid model path encoding") }
    return path
}

private class BytesReader(private val bytes: ByteArray) : StoreReader {
    private var offset = 0
    override fun read(buffer: ByteArray): Int {
        if (offset == bytes.size) return -1
        val n = minOf(buffer.size, bytes.size - offset)
        bytes.copyInto(buffer, 0, offset, offset + n)
        offset += n
        return n
    }
    override fun close() = Unit
}

/** Reverify the installed pack at each open and check actual language metadata. */
suspend fun openTinyAsr(installed: InstalledModel): TinyAsr {
    val asr = openTinyAsr(installed.store.config(installed.manifest, installed.shared))
    if (asr.capabilities.availableLanguages != installed.manifest.languages.toSet()) {
        val failure = AsrException.ModelRevisionMismatch("model language metadata differs")
        try { asr.close() } catch (cleanup: Throwable) { if (cleanup !== failure) failure.addSuppressed(cleanup) }
        throw failure
    }
    return asr
}

suspend fun <T> withTinyAsr(installed: InstalledModel, block: suspend (TinyAsr) -> T): T =
    withOpenedTinyAsr(openTinyAsr(installed), block)

internal interface StoreReader : AutoCloseable { fun read(buffer: ByteArray): Int }
internal interface StoreWriter : AutoCloseable { fun write(buffer: ByteArray, count: Int) }
internal interface StoreDigest : AutoCloseable { fun update(buffer: ByteArray, count: Int); fun finish(): String }
internal interface ModelFs {
    fun checkDirectory(path: String)
    fun createDirectory(path: String)
    fun read(path: String): StoreReader
    fun writeNew(path: String): StoreWriter
    fun removeFile(path: String)
    fun removeDirectory(path: String)
    fun sha256(): StoreDigest
}
internal expect fun modelFs(): ModelFs

internal fun ByteArray.hex(): String = joinToString("") { (it.toInt() and 255).toString(16).padStart(2, '0') }
