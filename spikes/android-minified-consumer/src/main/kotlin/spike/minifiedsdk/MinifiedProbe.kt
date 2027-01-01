package spike.minifiedsdk

import android.app.Activity
import android.app.Instrumentation
import android.os.Bundle
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.last
import top.aporia.tinyasr.*
import top.aporia.tinyasr.packs.*
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.security.MessageDigest

/** Ordinary SDK call sites reachable from Android's instrumentation entry.
 * Build/package proof only; never automatically started or permission-enabled.
 */
class MinifiedProbe : Instrumentation() {
    override fun onCreate(arguments: Bundle?) {
        super.onCreate(arguments)
        start()
    }

    override fun onStart() {
        val result = runCatching { runBlocking { withTimeout(120_000) { probe() } } }
        finish(if (result.isSuccess) Activity.RESULT_OK else Activity.RESULT_CANCELED,
            Bundle().apply { putString("receipt", result.getOrElse { "FAIL" }) })
    }

    private suspend fun probe(): String {
        val app = targetContext.applicationContext
        val bytes = ByteArray(482560)
        app.assets.open("tinyasr-fixture/en.f32le").use { source ->
            var at = 0
            while (at < bytes.size) {
                val n = source.read(bytes, at, bytes.size - at)
                check(n > 0)
                at += n
            }
            check(source.read() == -1)
        }
        check(MessageDigest.getInstance("SHA-256").digest(bytes).joinToString("") {
            (it.toInt() and 255).toString(16).padStart(2, '0')
        } == "06cc04ae48489b7b21000a2c3bfb6f21d687757791824dd16a5288998aaeed3f")
        val pcm = FloatArray(bytes.size / 4).also {
            ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN).asFloatBuffer().get(it)
        }
        val root = File(app.filesDir, "tinyasr-minified-probe-models")
        check(root.mkdir()) // Fresh owned private store only; never overwrite.
        val packs = AndroidModelPacks(app)
        val store = ModelStore(root.canonicalPath)
        val models = ModelSet.auto(packs.latin)
        val installed = store.install(models)
        store.install(models, ModelSource { error("verified model blobs must be reused") })
        return withTinyAsr(installed) { asr ->
            check(asr.capabilities.upstreamApiVersion == 10)
            val file = asr.transcribe(PcmSource.fromSamples(pcm), Language.English)
            val autoFile = asr.transcribe(PcmSource.fromSamples(pcm), Language.auto())
            val live = asr.recognize(PcmSource.fromSamples(pcm), Language.English).last()
            val autoLive = asr.recognize(PcmSource.fromSamples(pcm)).last()
            check(file.completion == Completion.SPEECH && file.units.size == 17 && autoFile.units == file.units)
            check(live.completion == Completion.SPEECH && live.confirmed.size == 17 && autoLive.confirmed == live.confirmed)
            "PASS abi=10 fileUnits=17 liveUnits=17"
        }
    }
}
