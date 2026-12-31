package tinyasr

import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive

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
)

internal val ROLE_FILES = mapOf("asr" to "asr.tzf", "vad" to "vad.onnx", "paragraph" to "paragraph.tpar")
private const val MARKER = "installed.manifest"
private const val READY = "ready"
private const val BLOCK = 64 * 1024

/**
 * Offline, host-chosen, existing private directory. Each revision is exclusive:
 * readers require the exact supplied manifest marker and all verified files.
 * No implicit download, overwrite or repair. I/O is synchronous on caller
 * context; callers can choose a suitable dispatcher.
 */
class ModelStore internal constructor(directory: String, private val fs: ModelFs) {
    constructor(directory: String) : this(directory, modelFs())
    private val root = modelPath(directory).trimEnd('/')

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
        currentCoroutineContext().ensureActive()
        fs.checkDirectory(root)
        val dir = revisionPath(manifest)
        fs.createDirectory(dir) // exclusive; an existing entry is never removed
        val owned = mutableListOf<String>()
        try {
            for (file in manifest.files) {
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
            // Re-read the written bytes, not only the input stream. A partial
            // write or failed close must not become a committed package.
            verifyFiles(dir, manifest)
            currentCoroutineContext().ensureActive()
            val marker = "$dir/$MARKER"
            fs.writeNew(marker).use { out ->
                owned.add(marker)
                val bytes = manifest.marker()
                out.write(bytes, bytes.size)
            }
            val installed = InstalledModel(this, manifest)
            currentCoroutineContext().ensureActive()
            // Exclusive creation of a directory is the commit point. A reader
            // cannot observe a partly written commit marker.
            fs.createDirectory("$dir/$READY")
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

    internal suspend fun config(manifest: ModelManifest): TinyAsrConfig {
        verifyInstalled(manifest)
        return TinyAsrConfig(manifest.files.map { ModelAsset(it.role, "${revisionPath(manifest)}/${ROLE_FILES.getValue(it.role)}") })
    }

    private fun revisionPath(manifest: ModelManifest) = "$root/${manifest.revision}"

    private suspend fun verifyInstalled(manifest: ModelManifest) {
        currentCoroutineContext().ensureActive()
        fs.checkDirectory(root)
        val dir = revisionPath(manifest)
        fs.checkDirectory(dir)
        fs.checkDirectory("$dir/$READY")
        val marker = manifest.marker()
        fs.read("$dir/$MARKER").use { input ->
            val actual = ByteArray(marker.size)
            var offset = 0
            // A bounded marker cannot allocate from untrusted file size.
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
        verifyFiles(dir, manifest)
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
    val asr = openTinyAsr(installed.store.config(installed.manifest))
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
