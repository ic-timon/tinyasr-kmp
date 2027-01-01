import top.aporia.tinyasr.*
import top.aporia.tinyasr.packs.LatinPack
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.flow.last
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.file.Files
import java.nio.file.Path

/** Ordinary local Maven consumer. Only Latin coordinate, no model paths. */
fun main()=runBlocking {
    val store=ModelStore(checkNotNull(System.getenv("TINYASR_PACK_STORE")))
    val set=ModelSet.auto(LatinPack)
    val installed=store.install(set)
    store.install(set,ModelSource { error("verified shared content must be reused") })
    val bytes=Files.readAllBytes(Path.of(checkNotNull(System.getenv("TINYASR_PACK_PCM"))))
    val pcm=FloatArray(bytes.size/4)
    ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN).asFloatBuffer().get(pcm)
    withTinyAsr(installed) { asr ->
        val expected=asr.recognize(PcmSource.fromSamples(pcm),Language.English).last()
        val auto=asr.recognize(PcmSource.fromSamples(pcm)).last()
        check(expected.completion==Completion.SPEECH && auto.completion==Completion.SPEECH)
        check(expected.confirmed.isNotEmpty() && auto.confirmed==expected.confirmed)
        check(auto.language==Language.English.code && auto.languageDetection is LanguageDetection.Detected)
        println("PASS Linux selective bundled Latin/common Auto exact LIVE; "+auto.confirmed.size+" timed units; cache hit")
    }
}
