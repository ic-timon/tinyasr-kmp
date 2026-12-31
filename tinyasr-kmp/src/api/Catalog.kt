package tinyasr

import kotlinx.coroutines.flow.*
import tinyasr.internal.events.RecognitionCompletion
import tinyasr.internal.events.RecognitionReducer
import tinyasr.internal.lifecycle.LifecycleViolation
import tinyasr.internal.lifecycle.SessionOwner
import tinyasr.internal.pcm.PcmInput

/**
 * Provisional explicit installed-pack catalog. No guessed pack priorities:
 * one owner per exact language, at most one LID-bearing detector pack.
 * Validate each pack's actual metadata sequentially at open, retain no
 * permanently loaded catalog model, then open only the necessary pack(s)
 * sequentially for a task. No model downloads or cache budget policy.
 */
suspend fun openTinyAsr(models: List<InstalledModel>): TinyAsr {
    val packs = models.toList()
    if (packs.isEmpty()) throw AsrException.ModelUnavailable("no installed model packs")
    val byLanguage = linkedMapOf<LanguageCode, InstalledModel>()
    for (pack in packs) for (code in pack.manifest.languages) {
        if (byLanguage.put(code, pack) != null)
            throw AsrException.ModelUnavailable("overlapping installed language owners")
    }
    val detectors = packs.filter { p -> p.manifest.files.any { it.role == "lid" } }
    if (detectors.size > 1) throw AsrException.ModelUnavailable("exactly one catalog LID pack allowed")
    val detector = detectors.singleOrNull()
    for (pack in packs) withTinyAsr(pack) { runtime ->
        if (runtime.capabilities.upstreamApiVersion != 10 ||
            runtime.capabilities.supportsLanguageDetection != (pack === detector))
            throw AsrException.Protocol("installed pack capability differs")
        // openTinyAsr(InstalledModel) already validates actual language set.
    }
    return CatalogTinyAsr(byLanguage.toMap(), detector)
}

suspend fun <T> withTinyAsr(models: List<InstalledModel>, block: suspend (TinyAsr) -> T): T =
    withOpenedTinyAsr(openTinyAsr(models), block)

private class CatalogTinyAsr(
    private val byLanguage: Map<LanguageCode, InstalledModel>,
    private val detector: InstalledModel?,
) : TinyAsr {
    // Catalog lease is resource-free; each opened pack owns its own model
    // and session leases. Closing catalog waits for all scoped pack cleanup.
    private val owner = SessionOwner()
    private val closed = MutableStateFlow(false)
    override val capabilities = AsrCapabilities(byLanguage.keys.toSet(), true, detector != null, 10)

    private fun pack(code: LanguageCode): InstalledModel =
        byLanguage[code] ?: throw AsrException.Unsupported("language not installed")
    private fun active() { if (closed.value) throw AsrException.Closed() }

    private suspend fun <T> lease(block: suspend () -> T): T {
        active()
        return try { owner.withCollection(block) }
        catch (e: LifecycleViolation) {
            if (e.message == "owner closing") throw AsrException.Closed()
            throw AsrException.Protocol("invalid catalog lifecycle")
        }
    }

    private suspend fun <T> select(
        audio: AudioInput, language: Language, prefixLimit: Int,
        block: suspend (TaskLanguage, PcmInput?, TinyAsr?) -> T,
    ): T {
        val input = sourceInput(audio)
        return when (language) {
            is Language.Exact -> withTinyAsr(pack(language.code)) { runtime ->
                block(TaskLanguage(language.code), input, runtime)
            }
            is Language.Auto -> {
                val lid = detector ?: throw AsrException.Unsupported("LID model unavailable")
                checkFallback(language, capabilities.availableLanguages)
                withTinyAsr(lid) { runtime ->
                    // Only the existing checked Mac local runtime is used.
                    val local = runtime as LocalTinyAsr
                    local.autoInput(input, language, capabilities.availableLanguages, prefixLimit) { selected, replay ->
                        val code = selected.code
                        if (code == null) block(selected, null, null)
                        else {
                            val chosen = pack(code)
                            if (chosen === lid) block(selected, replay, runtime)
                            else {
                                // Detector native call has settled; close its
                                // pack before opening another ASR pack.
                                runtime.close()
                                withTinyAsr(chosen) { selectedRuntime -> block(selected, replay, selectedRuntime) }
                            }
                        }
                    }
                }
            }
        }
    }

    override fun transcribeChunks(audio: PcmSource, language: Language, options: TranscriptionOptions): Flow<TranscriptChunk> = flow {
        lease {
            validateBeamWidth(options.beamWidth)
            validateContext(options.context)
            select(audio, language, LID_PREFIX_FRAMES) { selected, input, runtime ->
                val code = selected.code
                if (code == null) emit(TranscriptChunk.Completed(null, Completion.NO_SPEECH, selected.detection))
                else checkNotNull(runtime).transcribeChunks(Source.wrap(checkNotNull(input)), Language.Exact(code), options)
                    .collect { chunk ->
                        emit(if (chunk is TranscriptChunk.Completed) chunk.copy(languageDetection = selected.detection) else chunk)
                    }
            }
        }
    }

    override suspend fun transcribe(audio: PcmSource, language: Language, options: TranscriptionOptions): Transcript =
        collectTranscript(transcribeChunks(audio, language, options))

    override fun recognize(audio: AudioInput, language: Language, options: StreamingOptions): Flow<RecognitionUpdate> = flow {
        lease {
            validateBeamWidth(options.beamWidth)
            validateContext(options.context)
            select(audio, language, AUTO_LIVE_PREFIX_FRAMES) { selected, input, runtime ->
                val code = selected.code
                if (code == null) {
                    val snapshot = RecognitionReducer().finish(RecognitionCompletion.NO_SPEECH)
                    emit(PublicUpdate(snapshot, null, selected.detection))
                } else checkNotNull(runtime).recognize(Source.wrap(checkNotNull(input)), Language.Exact(code), options)
                    .collect { update -> emit(SelectedUpdate(update, selected.detection)) }
            }
        }
    }

    override suspend fun detectLanguage(audio: PcmSource, options: LanguageDetectionOptions): LanguageDetection = lease {
        val lid = detector ?: throw AsrException.Unsupported("LID model unavailable")
        val effective = if (options.candidates.isEmpty())
            LanguageDetectionOptions(capabilities.availableLanguages.sortedBy { it.value }, options.minimumConfidence) else options
        withTinyAsr(lid) { it.detectLanguage(audio, effective) }
    }

    override suspend fun prewarm(language: LanguageCode) = lease {
        withTinyAsr(pack(language)) { it.prewarm(language) }
    }

    override suspend fun close() {
        try { owner.close(); closed.value = true }
        catch (e: LifecycleViolation) { throw AsrException.Protocol("cannot close from active catalog task") }
    }
}

private class SelectedUpdate(
    private val original: RecognitionUpdate,
    override val languageDetection: LanguageDetection?,
) : RecognitionUpdate by original
