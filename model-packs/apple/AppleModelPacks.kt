@file:OptIn(kotlinx.cinterop.ExperimentalForeignApi::class)

package io.github.ictimon.tinyasr.packs

import platform.Foundation.NSBundle
import kotlinx.cinterop.*
import platform.posix.PATH_MAX
import platform.posix.realpath
import io.github.ictimon.tinyasr.*

/** Explicit host resource bundle holder. No global discovery or I/O until
 * the selected model source is consumed. */
class AppleModelPacks(private val hostBundle: NSBundle) {
    val common: ModelPack by lazy { commonPack(this) }

    /** Separate compiled pack bindings provide the fixed pack name. */
    fun source(pack: String): ModelSource {
        if (pack !in setOf("common", "latin", "mandarin", "cantonese"))
            throw AsrException.InvalidInput("unknown Apple model pack")
        return ModelSource { asset ->
            val host = hostBundle.resourcePath
                ?: throw AsrException.ModelMissing("host resource bundle missing")
            val physicalHost = physicalPath(host)
            val expectedBundle = "$physicalHost/TinyASRModels/$pack.bundle"
            val resourceBundle = NSBundle.bundleWithPath(expectedBundle)
                ?: throw AsrException.ModelMissing("selected Apple model bundle missing")
            val resources = resourceBundle.resourcePath
                ?: throw AsrException.ModelMissing("selected Apple resource directory missing")
            val physical = physicalPath(resources)
            // Allow normal flat (iOS) or Contents/Resources (macOS) layout
            // but not a redirected nested bundle or resource directory.
            if (physicalPath(resourceBundle.bundlePath) != expectedBundle ||
                physical != expectedBundle && physical != "$expectedBundle/Contents/Resources")
                throw AsrException.ModelUnavailable("Apple model bundle escaped its expected location")
            ModelSource.local(physical).open(asset)
        }
    }

    private fun physicalPath(path: String): String = memScoped {
        // Foundation can preserve /tmp even after URL normalization.
        val buffer = allocArray<ByteVar>(PATH_MAX)
        realpath(path, buffer)?.toKString()
            ?: throw AsrException.ModelMissing("Apple model resource path unavailable")
    }
}
