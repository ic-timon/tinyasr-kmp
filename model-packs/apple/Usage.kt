@file:OptIn(kotlinx.cinterop.ExperimentalForeignApi::class)
import platform.Foundation.NSBundle
import io.github.ictimon.tinyasr.*
import io.github.ictimon.tinyasr.packs.*
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.*

fun main(args: Array<String>) = runBlocking {
    require(args.size == 2)
    val packs = AppleModelPacks(NSBundle.mainBundle)
    val set = ModelSet.auto(packs.latin, packs.mandarin)
    val store = ModelStore(args[0])
    val installed = store.install(set)
    store.install(set, ModelSource { error("verified shared content must be reused") })
    withTinyAsr(installed) { asr ->
        for ((language, fixture) in listOf(Language.English to "en", Language.MandarinSimplified to "zh")) {
            val pcm = pcmFile("${args[1]}/pcm/$fixture.f32le")
            val expected = asr.recognize(PcmSource.fromSamples(pcm), language).last()
            val actual = asr.recognize(PcmSource.fromSamples(pcm)).last()
            check(actual.confirmed == expected.confirmed && actual.language == language.code)
            check(actual.completion == Completion.SPEECH && actual.languageDetection is LanguageDetection.Detected)
            println("Apple bundled Auto ${actual.language?.value}: ${actual.confirmed.size} timed units; explicit same-mode equal")
        }
    }
}
