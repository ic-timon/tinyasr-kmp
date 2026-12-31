package io.github.ictimon.tinyasr

import kotlinx.coroutines.flow.Flow

/** Provisional, exact public HTTPS source identity. The host fetcher defines
 * transport/authentication/redirect policy; the SDK never accesses the URL. */
data class CompressedModelFile(val role: String, val source: String, val sizeBytes: Long, val sha256: String)

class ModelDownload(val manifest: ModelManifest, files: List<CompressedModelFile>) {
    private val records = files.toList()
    val files: List<CompressedModelFile> get() = records.toList()
    init {
        val roles = records.map { it.role }
        if (roles.distinct().size != roles.size || roles.toSet() != manifest.files.map { it.role }.toSet() ||
            records.any { f -> f.sizeBytes <= 0 || f.sha256.length != 64 ||
                f.sha256.any { it !in '0'..'9' && it !in 'a'..'f' } || !validSource(f.source) })
            throw AsrException.InvalidInput("invalid compressed model manifest")
    }

    internal fun receipt(): ByteArray = buildString {
        append("tinyasr-model-download/1\n")
        for (f in records.sortedBy { it.role }) {
            append(f.role).append('=').append(f.sizeBytes).append(':').append(f.sha256).append(':').append(f.source).append('\n')
        }
    }.encodeToByteArray()

    private fun validSource(source: String): Boolean =
        source.length in 9..2048 && source.startsWith("https://") &&
            source.removePrefix("https://").substringBefore('/').isNotEmpty() &&
            source.none { it.code !in 33..126 || it in "@?#\\" }
}

/** Explicit cold byte source, at most 64 KiB per nonempty chunk. No default
 * implementation; caller owns networking and must honor Flow cancellation. */
fun interface ModelFetcher {
    fun fetch(source: String): Flow<ByteArray>
}
