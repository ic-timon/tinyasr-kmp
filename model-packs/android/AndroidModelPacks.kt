package io.github.ictimon.tinyasr.packs

import android.content.Context
import android.content.res.AssetManager
import kotlinx.coroutines.flow.flow
import io.github.ictimon.tinyasr.*

/** One host-owned application asset context for a scoped model set.
 * No OS permission request, device access or network. */
class AndroidModelPacks(context: Context) {
    private val assets = (context.applicationContext
        ?: throw AsrException.InvalidInput("application context required")).assets
    val common: ModelPack by lazy { commonPack(this) }

    /** For separately installed typed pack bindings; opens only an exact asset
     * under the given pack prefix, never scans the application's assets. */
    fun source(pack: String): ModelSource = ModelSource { asset -> flow {
        // AGP treats .gz assets as precompressed input and strips the suffix.
        // A neutral final extension preserves the exact upstream encoded bytes.
        val path = "tinyasr-models/$pack/${asset.name}.pack"
        val stream = try { assets.open(path, AssetManager.ACCESS_STREAMING) }
        catch (_: java.io.FileNotFoundException) { throw AsrException.ModelMissing("bundled Android model asset missing") }
        stream.use {
            val block = ByteArray(64 * 1024)
            while (true) {
                val count = it.read(block)
                if (count == -1) break
                if (count <= 0) throw AsrException.ModelCorrupt("invalid Android model asset read")
                emit(block.copyOf(count))
            }
        }
    } }
}
