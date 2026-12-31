import io.github.ictimon.tinyasr.*
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.*

private const val PIN = "0b8ad96c026b90e3d47e20fa2b3d7b0c87a68239"

fun main(args: Array<String>) = runBlocking {
    require(args.size == 2)
    val root = args[1]
    val models = ModelSource.local("$root/models-粵語🙂")
    val common = ModelPack("$PIN-common", assets = listOf(
        PackAsset(ModelRole.VAD, "silero_vad.onnx", 2204103, "f6f4407b41e05e277e7f5cfd9b9ae957b1dfe763c6076a934734c0b448e09b31"),
        PackAsset(ModelRole.LID, "tinylid.bin", 4443098, "fd4535843d26625a3267b5ca269e145007c62188da718672930bb409653e64bc"),
    ), source = sharedSource(models))
    val englishPack = ModelPack("$PIN-en", listOf("en", "es", "it", "pt").map(::LanguageCode),
        listOf(PackAsset(ModelRole.ASR, "en-es-it-pt.tzf", 36923569, "93d31b5893148bc52012611ad0075fd84d1b51eee5b32bac8fca39fa1c8afdf3")),
        listOf(common), source = models)
    val mandarinPack = ModelPack("$PIN-zh", listOf("zh-Hans", "zh-Hant").map(::LanguageCode),
        listOf(PackAsset(ModelRole.ASR, "zh.tzf", 49852403, "77e634e6b16298862169df056b9f279dc9d4fd13f982eccc4f690c86a35e1bdd")),
        listOf(common), source = models)

    val store = ModelStore(args[0])
    val set = ModelSet.auto(englishPack, mandarinPack)
    val installed = store.install(set)
    // An explicit second install verifies existing content without refetch.
    store.install(set, ModelSource { error("verified blobs should be reused") })
    withTinyAsr(installed) { asr ->
        for ((code, name) in listOf(Language.English to "en", Language.MandarinSimplified to "zh")) {
            val pcm = pcmFile("$root/pcm/$name.f32le")
            val expected = asr.recognize(PcmSource.fromSamples(pcm), code).last()
            val actual = asr.recognize(PcmSource.fromSamples(pcm)).last()
            check(actual.confirmed == expected.confirmed && actual.language == code.code)
            check(actual.completion == Completion.SPEECH && actual.languageDetection is LanguageDetection.Detected)
            println("Auto ${actual.language?.value}: ${actual.confirmed.size} timed units; explicit same-mode equal")
        }
    }
}
