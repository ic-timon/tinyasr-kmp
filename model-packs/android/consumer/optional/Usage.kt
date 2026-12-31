package spike.models

import android.content.Context
import io.github.ictimon.tinyasr.*
import io.github.ictimon.tinyasr.packs.*
import kotlinx.coroutines.flow.collect

/** Ordinary source-free API sample, not a launchable component or a runtime test. */
suspend fun recognizeBundled(
    applicationContext: Context,
    privateExistingStore: String,
    pcm: PcmSource,
    render: (RecognitionUpdate) -> Unit,
) {
    val packs = AndroidModelPacks(applicationContext)
    val installed = ModelStore(privateExistingStore).install(
        ModelSet.auto(packs.latin, packs.mandarin, shared = listOf(packs.paragraph))
    )
    withTinyAsr(installed) { asr ->
        asr.recognize(pcm).collect { render(it) }
    }
}
