import io.github.ictimon.tinyasr.*
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.*

private const val REVISION = "0b8ad96c026b90e3d47e20fa2b3d7b0c87a68239-en-es-it-pt"
private const val ABC_SHA = "ba7816bf8f01cfea414140de5dae2223b00361a396177a9cb410ff61f20015ad"

fun main(args: Array<String>) = runBlocking {
    require(args.size == 2)
    val root = args[0] // Existing empty dedicated directory, physically resolved.
    val fixture = args[1]
    val store = ModelStore(root)

    // Tiny actual filesystem/SHA-256 controls, no model parsing required.
    val tiny = ModelManifest("tiny", listOf(LanguageCode("en")), listOf(
        ModelFile("asr", 3, ABC_SHA), ModelFile("vad", 3, ABC_SHA)
    ))
    val bytes = "abc".encodeToByteArray()
    val owned = ModelInput.Bytes(bytes)
    bytes.fill(0)
    val inputs = mapOf("asr" to owned, "vad" to owned)
    check(runCatching { store.install(tiny, inputs, "wrong") }.exceptionOrNull() is AsrException.ModelRevisionMismatch)
    check(runCatching { store.open(tiny, "tiny") }.exceptionOrNull() is AsrException.ModelMissing)
    check(runCatching { store.install(tiny, inputs + ("vad" to ModelInput.Bytes("abd".encodeToByteArray())), "tiny") }
        .exceptionOrNull() is AsrException.ModelCorrupt)
    store.install(tiny, inputs, "tiny") // prior failed attempt rolled back safely
    val tinyInstalled = store.open(tiny, "tiny")
    check(runCatching { store.install(tiny, inputs, "tiny") }.exceptionOrNull() is AsrException.ModelUnavailable)
    val different = ModelManifest("tiny", listOf(LanguageCode("es")), tiny.files)
    check(runCatching { store.open(different, "tiny") }.exceptionOrNull() is AsrException.ModelRevisionMismatch)
    // Only modify our own tiny scratch fixture, never real installed weights.
    overwriteFixture("$root/tiny/asr.tzf", "abd".encodeToByteArray())
    check(runCatching { store.open(tiny, "tiny") }.exceptionOrNull() is AsrException.ModelCorrupt)
    check(runCatching { openTinyAsr(tinyInstalled) }.exceptionOrNull() is AsrException.ModelCorrupt)
    removeFixture("$root/tiny/asr.tzf")
    check(runCatching { store.open(tiny, "tiny") }.exceptionOrNull() is AsrException.ModelMissing)
    linkFixture("$root/tiny/asr.tzf", "$root/tiny/vad.onnx")
    check(runCatching { store.open(tiny, "tiny") }.exceptionOrNull() is AsrException.ModelUnavailable)
    removeFixture("$root/tiny/asr.tzf")
    linkFixture("$root/link", "$root/tiny")
    check(runCatching { ModelStore("$root/link") }.exceptionOrNull() is AsrException.ModelUnavailable)
    removeFixture("$root/link")

    // Caller supplies trusted, pinned metadata, paths or bytes. No implicit
    // source download or manual role path assembly after installation.
    val manifest = ModelManifest(REVISION, listOf("en", "es", "it", "pt").map(::LanguageCode), listOf(
        ModelFile("asr", 36923569, "93d31b5893148bc52012611ad0075fd84d1b51eee5b32bac8fca39fa1c8afdf3"),
        ModelFile("vad", 2204103, "f6f4407b41e05e277e7f5cfd9b9ae957b1dfe763c6076a934734c0b448e09b31"),
        ModelFile("paragraph", 809036, "0a1d94dd4580a67ba3a38946ff66681e2640bf02e411604410a12b6103896ac9"),
    ))
    val models = "$fixture/models-粵語🙂"
    store.install(manifest, mapOf(
        "asr" to ModelInput.LocalFile("$models/en-es-it-pt.tzf"),
        "vad" to ModelInput.LocalFile("$models/silero_vad.onnx"),
        "paragraph" to ModelInput.LocalFile("$models/tinypar.tpar"),
    ), REVISION)
    val installed = store.open(manifest, REVISION)
    val samples = pcmFile("$fixture/pcm/en.f32le")
    withTinyAsr(installed) { asr ->
        check(asr.capabilities.availableLanguages == manifest.languages.toSet())
        val file = asr.transcribe(PcmSource.fromSamples(samples), Language.English)
        check(file.completion == Completion.SPEECH && file.units.size == 17 && file.text.isNotBlank())
        val final = asr.recognize(PcmSource.fromSamples(samples), Language.English).last()
        check(final.completion == Completion.SPEECH && final.confirmed.size == 17)
    }
    println("PASS ModelStore offline bytes/files/revision/integrity/reopen/public FILE/LIVE")
}
