package io.github.ictimon.tinyasr.audio.consumer.proposal

import kotlinx.coroutines.*
import kotlinx.coroutines.flow.collect
import io.github.ictimon.tinyasr.proposal.*
import io.github.ictimon.tinyasr.audio.proposal.*

/** Host owns its explicit start action, permission UI and backend factory.
 * This compiles against the exact core contract; the recognizer is not run. */
suspend fun atUserStart(
    micHost: MicrophoneHost,
    readyAsr: TinyAsr,
    controls: suspend (Microphone) -> Unit,
    render: (String) -> Unit,
    denied: (AuthorizationResult.Rejected) -> Unit,
) {
    micHost.withAuthorization { authorization ->
        when (authorization) {
            is AuthorizationResult.Rejected -> denied(authorization)
            is AuthorizationResult.Ready -> withMicrophone(authorization.config) { mic ->
                coroutineScope {
                    // UI can wire mic.stop() to Stop (does not await collector).
                    // Cancel cancels this owning scope.
                    val actions = launch { controls(mic) }
                    try {
                        readyAsr.recognize(mic, Language.auto()).collect { render(it.text) }
                    } finally { actions.cancelAndJoin() }
                }
            }
        }
    }
}

/** Record-only, no ASR service tree. Explicit host-owned consumer only;
 * actual WAV/file sinks remain G8-02, never default recording storage. */
suspend fun pcmOnly(
    host: MicrophoneHost,
    consume: suspend (PcmChunk) -> Unit,
    stop: suspend (Microphone) -> Unit,
) = host.withAuthorization { auth ->
    when (auth) {
        is AuthorizationResult.Rejected -> throw CaptureException(auth.reason)
        is AuthorizationResult.Ready -> withMicrophone(auth.config) { mic ->
            coroutineScope {
                val stopping = launch { stop(mic) }
                try { mic.chunks.collect { consume(it) } }
                finally { stopping.cancelAndJoin() }
            }
        }
    }
}


// The host can open/prewarm its ASR before a user starts recording. The
// convenient action path has the same scoped authorization semantics;
// typed rejection/abort reaches the caller.
suspend fun recognizeAtUserStart(
    host: MicrophoneHost,
    readyAsr: TinyAsr,
    render: (String) -> Unit,
    controls: suspend (Microphone) -> Unit,
) = host.withMicrophone { mic ->
    coroutineScope {
        val stopping = launch { controls(mic) }
        try { readyAsr.recognize(mic, Language.auto()).collect { render(it.text) } }
        finally { stopping.cancelAndJoin() }
    }
}
