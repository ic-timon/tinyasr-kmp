import io.github.ictimon.tinyasr.*
import io.github.ictimon.tinyasr.packs.LatinPack
import io.github.ictimon.tinyasr.packs.MandarinPack
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.*

fun main(args: Array<String>) = runBlocking {
    require(args.size == 2)
    val store = ModelStore(args[0])
    val set = ModelSet.auto(LatinPack, MandarinPack)
    val installed = store.install(set)
    // Cache hit: re-open verified decoded content without touching JAR sources.
    store.install(set, ModelSource { error("verified shared content must be reused") })
    withTinyAsr(installed) { asr ->
        for ((language, fixture) in listOf(Language.English to "en", Language.MandarinSimplified to "zh")) {
            val pcm = pcmFile("${args[1]}/pcm/$fixture.f32le")
            val expected = asr.recognize(PcmSource.fromSamples(pcm), language).last()
            val auto = asr.recognize(PcmSource.fromSamples(pcm)).last()
            check(auto.confirmed == expected.confirmed && auto.language == language.code)
            check(auto.completion == Completion.SPEECH && auto.languageDetection is LanguageDetection.Detected)
            println("Bundled Auto ${auto.language?.value}: ${auto.confirmed.size} timed units; explicit same-mode equal")
        }
    }
}
