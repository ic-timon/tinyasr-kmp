// Optional G8 namespace shape only. No permission request or capture implementation.
package top.aporia.tinyasr.proposal.audio

import top.aporia.tinyasr.proposal.AudioInput

// Placeholder for a host-authorized capture config; actual platform grants
// and construction remain G8 decisions, not part of the core freeze.
interface AuthorizedMicrophoneConfig

interface CaptureInput : AudioInput {
    suspend fun stop()
    suspend fun close()
}

suspend fun <T> withMicrophone(
    authorizedConfig: AuthorizedMicrophoneConfig,
    block: suspend (CaptureInput) -> T,
): T = error("G8 compile-only capture seam; no microphone implementation")
