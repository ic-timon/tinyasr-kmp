import io.github.ictimon.tinyasr.*
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.*

private const val HF = "https://huggingface.co/TelegramMessenger/TinyASR/resolve/0b8ad96c026b90e3d47e20fa2b3d7b0c87a68239/models/"
private const val REVISION = "0b8ad96c026b90e3d47e20fa2b3d7b0c87a68239-en-es-it-pt"
private const val ABC_SHA = "ba7816bf8f01cfea414140de5dae2223b00361a396177a9cb410ff61f20015ad"
private const val GZIP = "1f8b08000000000002ff4b4c4a0600c241243503000000"
private const val GZIP_SHA = "a2d96298062e688d500a061e895e306f47ee3d421a7a066c4c7dde6d6ca0fbee"

private fun bytes(hex: String) = hex.chunked(2).map { it.toInt(16).toByte() }.toByteArray()
private fun tiny(revision: String, hex: String, digest: String): ModelDownload {
    val manifest = ModelManifest(revision, listOf(LanguageCode("en")),
        listOf("asr", "vad").map { ModelFile(it, 3, ABC_SHA) })
    return ModelDownload(manifest, manifest.files.map {
        CompressedModelFile(it.role, "https://fixture.invalid/${it.role}.gz", hex.length.toLong() / 2, digest)
    })
}

fun main(args: Array<String>) = runBlocking {
    require(args.size == 3)
    val store = ModelStore(args[0])
    val compressedRoot = args[1]
    val pcmRoot = args[2]

    // Verify strict actual codecs and pin checks without network, including
    // malformed streams whose compressed hashes deliberately match.
    val failures = listOf(
        GZIP.dropLast(2) to "240586c713f06a17a616ce6416f57f1028c1a1a3b671546d391c4dcace062bc7",
        "1f8b08000000000002ff4b4c4a0600c341243503000000" to "4ed915a824220eb06af54b869266c3f3c9c07e72a3390154911a2ce40a177af5",
        GZIP + "21" to "49e871dd9dbc22a22be16dbba81965a64fc2f9cdbffd041f97f642602d81a08a",
        GZIP + GZIP to "1c9a048e11d0205ed12cd98d191d02fdf8d9c81796bfb2785c4144219e23d6d5",
        "1f8b08000000000002ff4b4c4a4e010011cd82ed04000000" to "a3bcc18b0e3e32a8100c04843c530f19a473af0cf7261e7026efb6d7a681aae9",
    )
    for ((i, pair) in failures.withIndex()) {
        val (encoded, pin) = pair
        val bad = tiny("invalid$i", encoded, pin)
        check(runCatching {
            store.download(bad, ModelFetcher { flowOf(bytes(encoded)) }, bad.manifest.revision)
        }.exceptionOrNull() is AsrException.ModelCorrupt)
        check(runCatching { store.open(bad.manifest, bad.manifest.revision) }.exceptionOrNull() is AsrException.ModelMissing)
    }
    val synthetic = tiny("retry", GZIP, GZIP_SHA)
    check(runCatching {
        store.download(synthetic, ModelFetcher { flow { emit(bytes(GZIP).copyOf(7)); error("offline") } }, "retry")
    }.exceptionOrNull() is AsrException.ModelUnavailable)
    check(runCatching {
        store.download(synthetic, ModelFetcher { flowOf(bytes(GZIP).copyOf(7)) }, "retry")
    }.exceptionOrNull() is AsrException.ModelCorrupt)
    check(runCatching {
        store.download(synthetic, ModelFetcher { flowOf(bytes(GZIP).also { it[3] = 1 }) }, "retry")
    }.exceptionOrNull() is AsrException.ModelCorrupt)
    val entered = CompletableDeferred<Unit>()
    val blocked = launch {
        store.download(synthetic, ModelFetcher { flow {
            emit(bytes(GZIP).copyOf(5))
            entered.complete(Unit)
            awaitCancellation()
        } }, "retry")
    }
    entered.await()
    blocked.cancelAndJoin()
    var calls = 0
    val fetcher = ModelFetcher { flow {
        calls++
        for (b in bytes(GZIP)) emit(byteArrayOf(b))
    } }
    val a = async { store.download(synthetic, fetcher, "retry") }
    val b = async { store.download(synthetic, fetcher, "retry") }
    a.await(); b.await()
    check(calls == 2) // one fetch per role across both calls
    val offline = ModelFetcher { error("valid cache must not call transport") }
    store.download(synthetic, offline, "retry")
    val conflict = ModelDownload(synthetic.manifest, synthetic.files.map { it.copy(source = it.source + "-changed") })
    check(runCatching { store.download(conflict, offline, "retry") }.exceptionOrNull() is AsrException.ModelRevisionMismatch)
    // Deliberately damage only our own synthetic receipt, never a real pack.
    val sourceReceipt = "${args[0]}/retry/download.manifest"
    overwriteReceipt(sourceReceipt, byteArrayOf(0))
    check(runCatching { store.open(synthetic.manifest, "retry") }.exceptionOrNull() is AsrException.ModelCorrupt)
    check(runCatching { store.download(synthetic, offline, "retry") }.exceptionOrNull() is AsrException.ModelCorrupt)
    check(runCatching { store.download(conflict, offline, "retry") }.exceptionOrNull() is AsrException.ModelCorrupt)
    removeReceipt(sourceReceipt)
    check(runCatching { store.open(synthetic.manifest, "retry") }.exceptionOrNull() is AsrException.ModelCorrupt)
    check(runCatching { store.download(synthetic, offline, "retry") }.exceptionOrNull() is AsrException.ModelCorrupt)
    check(runCatching { store.download(conflict, offline, "retry") }.exceptionOrNull() is AsrException.ModelCorrupt)
    val local = tiny("local", GZIP, GZIP_SHA)
    val abc = ModelInput.Bytes("abc".encodeToByteArray())
    store.install(local.manifest, mapOf("asr" to abc, "vad" to abc), "local")
    store.download(local, offline, "local") // true offline install, no origin assertion or fetch

    // Existing exact authorized HF compressed files are the explicit host
    // fetcher. No remote URL is accessed; every request is fixed in this map.
    val manifest = ModelManifest(REVISION, listOf("en", "es", "it", "pt").map(::LanguageCode), listOf(
        ModelFile("asr", 36923569, "93d31b5893148bc52012611ad0075fd84d1b51eee5b32bac8fca39fa1c8afdf3"),
        ModelFile("vad", 2204103, "f6f4407b41e05e277e7f5cfd9b9ae957b1dfe763c6076a934734c0b448e09b31"),
        ModelFile("paragraph", 809036, "0a1d94dd4580a67ba3a38946ff66681e2640bf02e411604410a12b6103896ac9"),
    ))
    val request = ModelDownload(manifest, listOf(
        CompressedModelFile("asr", HF + "en-es-it-pt.tzf.gz", 32201841, "7f2dcfcf16abd076769291aff538afa48ae08697c1ec69b90c7b9896f28b2e20"),
        CompressedModelFile("vad", HF + "silero_vad.onnx.gz", 1936861, "4f4fd094f7d05a852d037c5c190c91fd2c0b87047f4f788da63ad7322e7fbc13"),
        CompressedModelFile("paragraph", HF + "tinypar.tpar.gz", 714826, "cc84c450dd4e4fd84932e09f1e4154cced22ce2026a2e949d26ceeca072a4d50"),
    ))
    val sources = request.files.associate { it.source to "$compressedRoot/${it.source.substringAfterLast('/')}" }
    val localFetcher = ModelFetcher { source -> fileChunks(sources.getValue(source)) }
    store.download(request, localFetcher, REVISION)
    val installed = store.download(request, offline, REVISION)
    val input = pcmFile("$pcmRoot/pcm/en.f32le")
    withTinyAsr(installed) { asr ->
        val file = asr.transcribe(PcmSource.fromSamples(input), Language.English)
        check(file.completion == Completion.SPEECH && file.units.size == 17)
        val final = asr.recognize(PcmSource.fromSamples(input), Language.English).last()
        check(final.completion == Completion.SPEECH && final.confirmed.size == 17)
    }
    println("PASS explicit gzip cache integrity/failures/cancel/retry/dedup/offline/public FILE/LIVE")
}
