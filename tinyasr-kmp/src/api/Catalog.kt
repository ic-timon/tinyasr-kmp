package io.github.ictimon.tinyasr

import kotlinx.coroutines.flow.*
import io.github.ictimon.tinyasr.internal.events.RecognitionCompletion
import io.github.ictimon.tinyasr.internal.events.RecognitionReducer
import io.github.ictimon.tinyasr.internal.lifecycle.LifecycleViolation
import io.github.ictimon.tinyasr.internal.lifecycle.SessionOwner
import io.github.ictimon.tinyasr.internal.pcm.PcmInput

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
    return CatalogTinyAsr(byLanguage.toMap(), ::openTinyAsr,
        detector?.let { lid ->
            { input, language, limit, selected ->
                withTinyAsr(lid) { runtime ->
                    (runtime as LocalTinyAsr).autoInput(input, language, byLanguage.keys, limit) { decision, replay ->
                        // Keep detector model only if it owns the selected language.
                        // Selected task is scoped independently; close detector before new open.
                        if (decision.code != null && byLanguage[decision.code] !== lid) runtime.close()
                        selected(decision, replay, if (decision.code != null && byLanguage[decision.code] === lid) runtime else null)
                    }
                }
            }
        },
        detector?.let { lid -> { audio, options -> withTinyAsr(lid) { it.detectLanguage(audio, options) } } }
    )
}

suspend fun <T> withTinyAsr(models: List<InstalledModel>, block: suspend (TinyAsr) -> T): T =
    withOpenedTinyAsr(openTinyAsr(models), block)

internal class CatalogTinyAsr<P>(
    private val byLanguage: Map<LanguageCode, P>,
    private val open: suspend (P) -> TinyAsr,
    private val auto: (suspend (PcmInput, Language.Auto, Int, suspend (TaskLanguage, PcmInput?, TinyAsr?) -> Unit) -> Unit)?,
    private val detect: (suspend (PcmSource, LanguageDetectionOptions) -> LanguageDetection)?,
    private val supportsContext: Boolean = true,
) : TinyAsr {
    // Catalog lease is resource-free; each opened pack owns its own model
    // and session leases. Closing catalog waits for all scoped pack cleanup.
    private val owner = SessionOwner()
    private val closed = MutableStateFlow(false)
    override val capabilities = AsrCapabilities(byLanguage.keys.toSet(), true, detect != null, 10)

    private fun pack(code: LanguageCode): P =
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

    private suspend fun <T> withPack(pack: P, block: suspend (TinyAsr) -> T): T =
        withOpenedTinyAsr(open(pack), block)

    private suspend fun select(
        audio: AudioInput, language: Language, prefixLimit: Int,
        block: suspend (TaskLanguage, PcmInput?, TinyAsr?) -> Unit,
    ) {
        val input = sourceInput(audio)
        when (language) {
            is Language.Exact -> withPack(pack(language.code)) { runtime ->
                block(TaskLanguage(language.code), input, runtime)
            }
            is Language.Auto -> {
                val select = auto ?: throw AsrException.Unsupported("LID model unavailable")
                checkFallback(language, capabilities.availableLanguages)
                select(input, language, prefixLimit) { selected, replay, runtime ->
                    val code = selected.code
                    if (code == null) block(selected, null, null)
                    else if (runtime != null) block(selected, replay, runtime)
                    else withPack(pack(code)) { selectedRuntime -> block(selected, replay, selectedRuntime) }
                }
            }
        }
    }

    override fun transcribeChunks(audio: PcmSource, language: Language, options: TranscriptionOptions): Flow<TranscriptChunk> = flow {
        lease {
            validateBeamWidth(options.beamWidth)
            validateContext(options.context)
            if (!supportsContext && options.context != null) throw AsrException.Unsupported("context bias unavailable on this backend")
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
            if (!supportsContext && options.context != null) throw AsrException.Unsupported("context bias unavailable on this backend")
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
        val detector = detect ?: throw AsrException.Unsupported("LID model unavailable")
        val effective = if (options.candidates.isEmpty())
            LanguageDetectionOptions(capabilities.availableLanguages.sortedBy { it.value }, options.minimumConfidence) else options
        detector(audio, effective)
    }

    override suspend fun prewarm(language: LanguageCode) = lease {
        withPack(pack(language)) { it.prewarm(language) }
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
