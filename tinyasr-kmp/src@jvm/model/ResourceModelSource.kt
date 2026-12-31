package io.github.ictimon.tinyasr

import kotlinx.coroutines.flow.flow

/** Exact resources attached to an explicitly chosen class. No scanning.
 * The descriptor's compressed/decoded hashes verify the actual resource. */
fun ModelSource.Companion.resources(anchor: Class<*>, directory: String): ModelSource {
    if (!directory.startsWith('/') || !directory.endsWith('/') ||
        directory.split('/').any { it == "." || it == ".." } || '\u0000' in directory)
        throw AsrException.InvalidInput("absolute resource directory required")
    return ModelSource { asset -> flow {
        val input = anchor.getResourceAsStream(directory + asset.name)
            ?: throw AsrException.ModelMissing("bundled model resource missing")
        input.use {
            val block = ByteArray(64 * 1024)
            while (true) {
                val count = it.read(block)
                if (count == -1) break
                if (count <= 0) throw AsrException.ModelCorrupt("invalid resource read")
                emit(block.copyOf(count))
            }
        }
    } }
}
