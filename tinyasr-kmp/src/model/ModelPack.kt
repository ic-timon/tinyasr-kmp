package io.github.ictimon.tinyasr

import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flow

/** Provisional, content-pinned model composition. Names are logical relative
 * resource names, never inferred URLs or filesystem search patterns. */
enum class ModelRole(internal val key: String) {
    ASR("asr"), VAD("vad"), LID("lid"), PARAGRAPH("paragraph")
}
data class ModelEncoding(val sizeBytes: Long, val sha256: String)
data class PackAsset(
    val role: ModelRole,
    val name: String,
    val sizeBytes: Long,
    val sha256: String,
    val gzip: ModelEncoding? = null,
) {
    init {
        if (!safeName(name) || sizeBytes <= 0 || !validSha(sha256) ||
            gzip?.let { it.sizeBytes <= 0 || !validSha(it.sha256) } == true)
            throw AsrException.InvalidInput("invalid pack asset")
    }
    internal fun file() = ModelFile(role.key, sizeBytes, sha256)
}

private fun validSha(value: String) = value.length == 64 && value.all { it in '0'..'9' || it in 'a'..'f' }
private fun safeName(value: String) = value.length in 1..160 &&
    value.first().isLetterOrDigit() && value.all { it in 'a'..'z' || it in 'A'..'Z' ||
        it in '0'..'9' || it == '-' || it == '_' || it == '.' }

/** Dependencies are explicit immutable descriptors. A shared pack has no
 * languages and contains only common assets. ABI compatibility is exact. */
class ModelPack(
    val revision: String,
    languages: List<LanguageCode> = emptyList(),
    assets: List<PackAsset>,
    dependencies: List<ModelPack> = emptyList(),
    val abi: Int = 10,
    val source: ModelSource? = null,
) {
    private val codes = languages.toList()
    private val records = assets.toList()
    private val deps = dependencies.toList()
    val languages get() = codes.toList()
    val assets get() = records.toList()
    val dependencies get() = deps.toList()
    init {
        if (!safeName(revision) || revision.length > 80 || abi != 10 ||
            codes.distinct().size != codes.size || records.map { it.role }.distinct().size != records.size ||
            deps.size > 128 || deps.map { it.revision }.distinct().size != deps.size ||
            records.isEmpty() || codes.isEmpty() != records.none { it.role == ModelRole.ASR })
            throw AsrException.InvalidInput("invalid model pack descriptor")
    }
}

/** Explicit cold byte source. Chunks must be nonempty and <=64KiB.
 * Host owns any remote transport/authentication; no implicit network. */
fun interface ModelSource {
    fun open(asset: PackAsset): Flow<ByteArray>
    companion object {
        fun local(directory: String): ModelSource {
            val root = modelPath(directory).trimEnd('/')
            return ModelSource { asset -> flow {
                val fs = modelFs()
                fs.checkDirectory(root)
                fs.read("$root/${asset.name}").use { reader ->
                    val bytes = ByteArray(64 * 1024)
                    while (true) {
                        val n = reader.read(bytes)
                        if (n == -1) break
                        if (n <= 0 || n > bytes.size) throw AsrException.ModelCorrupt("invalid source read")
                        emit(bytes.copyOf(n))
                    }
                }
            } }
        }
    }
}

class ModelSet private constructor(internal val resolved: List<ResolvedPack>, internal val sources: Map<PackAsset, ModelSource>) {
    companion object {
        /** No guessed language priority, one compatible shared VAD/LID. */
        fun auto(vararg packs: ModelPack): ModelSet = auto(*packs, shared = emptyList())

        /** Apply additional explicit shared-only dependencies to every
         * language owner without rewriting the root pack descriptor. */
        fun auto(vararg packs: ModelPack, shared: List<ModelPack>): ModelSet {
            val additional = shared.toList()
            if (additional.size > 128 || additional.any { it.languages.isNotEmpty() } ||
                additional.map { it.revision }.distinct().size != additional.size)
                throw AsrException.InvalidInput("invalid shared model dependencies")
            if (packs.isEmpty() || packs.size > 128)
                throw AsrException.InvalidInput("invalid model set")
            val identities = mutableMapOf<String, ModelPack>()
            val owners = mutableSetOf<LanguageCode>()
            val sources = mutableMapOf<PackAsset, ModelSource>()
            fun visit(pack: ModelPack, active: Set<String>, visited: MutableSet<String>, result: MutableMap<ModelRole, PackAsset>) {
                if (pack.revision in active) throw AsrException.InvalidInput("model dependency cycle")
                val previous = identities.put(pack.revision, pack)
                if (previous != null && previous !== pack)
                    throw AsrException.ModelRevisionMismatch("conflicting pack revision")
                if (identities.size > 128 || active.size >= 32)
                    throw AsrException.InvalidInput("model dependency graph too large")
                if (!visited.add(pack.revision)) return
                for (asset in pack.assets) {
                    pack.source?.let { if (asset !in sources) sources[asset] = it }
                    val old = result.put(asset.role, asset)
                    if (old != null && old != asset)
                        throw AsrException.ModelRevisionMismatch("conflicting model role")
                }
                for (dep in pack.dependencies) {
                    if (dep.languages.isNotEmpty())
                        throw AsrException.InvalidInput("dependency must be a shared pack")
                    visit(dep, active + pack.revision, visited, result)
                }
            }
            val resolved = packs.map { pack ->
                if (pack.languages.isEmpty() || pack.languages.any { !owners.add(it) })
                    throw AsrException.InvalidInput("missing or overlapping language owner")
                val assets = linkedMapOf<ModelRole, PackAsset>()
                val visited = mutableSetOf<String>()
                visit(pack, emptySet(), visited, assets)
                for (dependency in additional) visit(dependency, setOf(pack.revision), visited, assets)
                if (ModelRole.VAD !in assets || ModelRole.LID !in assets)
                    throw AsrException.ModelMissing("automatic set requires explicit VAD and LID dependencies")
                val graph = visited.sorted()
                ResolvedPack(pack.revision, pack.languages, assets.values.toList(), graph)
            }
            for (role in listOf(ModelRole.VAD, ModelRole.LID, ModelRole.PARAGRAPH)) {
                val versions = resolved.map { p -> p.assets.firstOrNull { it.role == role }?.file() }.distinct()
                if (versions.size != 1) throw AsrException.ModelRevisionMismatch("incompatible shared model role ${role.name}")
            }
            // The existing catalog opens one detector owner; other ASR packs
            // do not need their own LID runtime.
            val byRevision = identities.values.associate { node ->
                node.revision to PackBinding(node.revision, nodeMarker(node))
            }
            return ModelSet(resolved.map { p ->
                p.copy(bindings = p.graph.map { node -> byRevision.getValue(node) })
            }, sources.toMap())
        }
    }
}

internal data class ResolvedPack(
    val revision: String, val languages: List<LanguageCode>, val assets: List<PackAsset>,
    val graph: List<String>, val bindings: List<PackBinding> = emptyList(),
)
internal data class PackBinding(val revision: String, val marker: ByteArray)

private fun nodeMarker(pack: ModelPack): ByteArray = buildString {
        append("tinyasr-composed-pack/1\nabi=10\nrevision=").append(pack.revision).append('\n')
        append("languages=").append(pack.languages.map { it.value }.sorted().joinToString(",")).append('\n')
        append("dependencies=").append(pack.dependencies.map { it.revision }.sorted().joinToString(",")).append('\n')
        for (asset in pack.assets.sortedBy { it.role.key }) {
            append(asset.role.key).append('=').append(asset.name).append(':')
                .append(asset.sizeBytes).append(':').append(asset.sha256)
            asset.gzip?.let { append(':').append(it.sizeBytes).append(':').append(it.sha256) }
            append('\n')
        }
    }.encodeToByteArray()

class InstalledModelSet internal constructor(internal val packs: List<InstalledModel>)

suspend fun openTinyAsr(models: InstalledModelSet): TinyAsr = openTinyAsr(models.packs)
suspend fun <T> withTinyAsr(models: InstalledModelSet, block: suspend (TinyAsr) -> T): T =
    withOpenedTinyAsr(openTinyAsr(models), block)
