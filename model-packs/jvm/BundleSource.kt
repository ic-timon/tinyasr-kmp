package io.github.ictimon.tinyasr.packs

import io.github.ictimon.tinyasr.*
import kotlinx.coroutines.flow.flow
import java.nio.file.Files
import java.nio.file.Path
import java.util.jar.JarFile

/** Explicit pack-source helper: only the anchor's own local JAR, never
 * classpath search, network, directory scanning or arbitrary URL loading. */
object BundledModelSource {
    fun jar(anchor: Class<*>, pack: String): ModelSource = ModelSource { asset -> flow {
        val location = anchor.protectionDomain?.codeSource?.location
            ?: throw AsrException.ModelUnavailable("model pack JAR identity unavailable")
        if (location.protocol != "file")
            throw AsrException.ModelUnavailable("local model pack JAR required")
        val path = try { Path.of(location.toURI()) }
        catch (_: Exception) { throw AsrException.ModelUnavailable("invalid model pack JAR identity") }
        if (!Files.isRegularFile(path))
            throw AsrException.ModelUnavailable("model pack must be supplied as a JAR")
        val entryName = "tinyasr-models/$pack/${asset.name}"
        JarFile(path.toFile()).use { jar ->
            val entry = jar.getJarEntry(entryName)
                ?: throw AsrException.ModelMissing("bundled model resource missing")
            val expected = asset.gzip?.sizeBytes ?: asset.sizeBytes
            if (entry.isDirectory || entry.size != expected)
                throw AsrException.ModelCorrupt("bundled model resource size differs")
            jar.getInputStream(entry).use { input ->
                val block = ByteArray(64 * 1024)
                while (true) {
                    val count = input.read(block)
                    if (count == -1) break
                    if (count <= 0) throw AsrException.ModelCorrupt("invalid model resource read")
                    emit(block.copyOf(count))
                }
            }
        }
    } }
}
