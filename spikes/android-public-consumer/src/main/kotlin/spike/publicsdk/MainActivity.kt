package spike.publicsdk

import android.app.Activity
import android.os.Bundle
import android.widget.Button
import android.widget.LinearLayout
import android.widget.TextView
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.last
import io.github.ictimon.tinyasr.*
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.security.MessageDigest

/** Standalone public SDK consumer. Host prepares the fixed licensed
 * input in private app storage; this app never requests a permission,
 * records audio, downloads models, or runs recognition at startup.
 */
class MainActivity : Activity() {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private var task: Job? = null

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val status = TextView(this).apply { text = "Provide verified local fixture, then Run." }
        val run = Button(this).apply { text = "Run offline fixture" }
        setContentView(LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            addView(run); addView(status)
        })
        run.setOnClickListener {
            if (task?.isActive != true) {
                run.isEnabled = false
                status.text = "Running local fixture…"
                val root = filesDir.canonicalFile
                task = scope.launch {
                    val result = try { runFixture(root) }
                    catch (e: CancellationException) { throw e }
                    catch (e: Exception) { "Not completed: ${e::class.simpleName}" }
                    ensureActive()
                    runOnUiThread {
                        if (!isDestroyed) {
                            status.text = result
                            run.isEnabled = true
                        }
                    }
                }
            }
        }
    }
    override fun onDestroy() {
        scope.cancel() // scoped task closes its own native model/session
        super.onDestroy()
    }
}

private suspend fun runFixture(appRoot: File): String {
    val inputs = File(appRoot, "tinyasr-input")
    val storeRoot = File(appRoot, "tinyasr-models")
    check(storeRoot.mkdir() || storeRoot.isDirectory)
    val revision = "0b8ad96c026b90e3d47e20fa2b3d7b0c87a68239-en-lid"
    val manifest = ModelManifest(revision, listOf("en", "es", "it", "pt").map(::LanguageCode), listOf(
        ModelFile("asr", 36923569, "93d31b5893148bc52012611ad0075fd84d1b51eee5b32bac8fca39fa1c8afdf3"),
        ModelFile("vad", 2204103, "f6f4407b41e05e277e7f5cfd9b9ae957b1dfe763c6076a934734c0b448e09b31"),
        ModelFile("lid", 4443098, "fd4535843d26625a3267b5ca269e145007c62188da718672930bb409653e64bc"),
    ))
    val store = ModelStore(storeRoot.canonicalPath)
    val installed = try {
        store.open(manifest, revision)
    } catch (_: AsrException.ModelMissing) {
        // First use only: install takes an exclusive revision directory;
        // an incomplete/corrupt existing revision is never replaced.
        store.install(manifest, mapOf(
            "asr" to ModelInput.LocalFile(File(inputs, "en-es-it-pt.tzf").absolutePath),
            "vad" to ModelInput.LocalFile(File(inputs, "silero_vad.onnx").absolutePath),
            "lid" to ModelInput.LocalFile(File(inputs, "tinylid.bin").absolutePath),
        ), revision)
    }
    val fixture = File(inputs, "en.f32le")
    check(fixture.length() == 482560L)
    val data = fixture.readBytes()
    check(data.size == 482560)
    val digest = MessageDigest.getInstance("SHA-256").digest(data).joinToString("") {
        (it.toInt() and 255).toString(16).padStart(2, '0')
    }
    check(digest == "06cc04ae48489b7b21000a2c3bfb6f21d687757791824dd16a5288998aaeed3f")
    val samples = FloatArray(data.size / 4).also {
        ByteBuffer.wrap(data).order(ByteOrder.LITTLE_ENDIAN).asFloatBuffer().get(it)
    }

    return withTinyAsr(installed) { asr ->
        val result = asr.transcribe(PcmSource.fromSamples(samples), Language.English)
        val live = asr.recognize(PcmSource.fromSamples(samples), Language.English).last()
        val auto = asr.transcribe(PcmSource.fromSamples(samples), Language.auto())
        check(result.completion == Completion.SPEECH && live.completion == Completion.SPEECH)
        check(auto.language == LanguageCode("en") && auto.units == result.units)
        "Completed: FILE ${result.units.size} units, LIVE ${live.confirmed.size} units, Auto ${auto.language?.value}"
    }
}
