@file:OptIn(kotlinx.cinterop.ExperimentalForeignApi::class)
import platform.Foundation.NSBundle
import io.github.ictimon.tinyasr.*
import io.github.ictimon.tinyasr.packs.*
import kotlinx.coroutines.*

private fun words(units:List<TimedText>)=units.filterNot { it.text=="\n" || it.text=="\n\n" }

fun main(args: Array<String>) = runBlocking {
    require(args.size==2)
    val packs=AppleModelPacks(NSBundle.mainBundle)
    val store=ModelStore(args[0])
    val plain=ModelSet.auto(packs.latin,packs.mandarin)
    val pcm=pcmFile("${args[1]}/pcm/en.f32le")
    val baseline=withTinyAsr(store.install(plain)){asr->
        asr.transcribe(PcmSource.fromSamples(pcm),Language.auto())
    }
    check(baseline.completion==Completion.SPEECH && baseline.units.size==17)
    val formatted=ModelSet.auto(packs.latin,packs.mandarin,shared=listOf(packs.paragraph))
    val selected=store.install(formatted)
    // Verified content (including optional paragraph) must not touch source bundles on cache hit.
    store.install(formatted,ModelSource { error("verified model content should be reused") })
    store.install(plain,ModelSource { error("original optional-free content should be reused") })
    val actual=withTinyAsr(selected){asr->asr.transcribe(PcmSource.fromSamples(pcm),Language.auto())}
    check(actual.completion==Completion.SPEECH && actual.language==baseline.language)
    check(words(actual.units)==words(baseline.units))
    println("Bundled optional paragraph: ${baseline.units.size} baseline / ${actual.units.size} formatted units; raw timed words equal")
}
