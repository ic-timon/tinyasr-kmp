package spike.audio

import kotlinx.coroutines.*
import kotlinx.coroutines.flow.collect
import io.github.ictimon.tinyasr.*
import io.github.ictimon.tinyasr.audio.*

/**
 * Compile-only public API usage. Real Activity owns permission request,
 * Lifecycle/focus callbacks and user action; this sample has no launched
 * component or RECORD_AUDIO permission, and cannot auto-start.
 */
class ForegroundAudioAttempt {
    private val access = AndroidMicrophoneAccess()
    val host = createAndroidMicrophoneHost(access)

    fun foreground(active: Boolean) = access.foreground(active)
    fun beginPermissionCheck() = access.beginPermissionCheck()
    fun observedPermission(observation: PermissionObservation) = access.permissionResult(observation)
    fun revoke() = access.revoke()
    fun microphoneMuted() = access.privacyMuted()
    fun cancel() = access.cancel()

    // Called only by a fresh foreground explicit Start after initial
    // permission result, or current explicit action for an existing grant.
    suspend fun start(
        asr: TinyAsr,
        awaitUserStop: suspend () -> Unit,
        render: (RecognitionUpdate) -> Unit,
    ) {
        check(access.explicitStart())
        host.withMicrophone { mic ->
            coroutineScope {
                val controls = launch { awaitUserStop(); mic.stop() }
                try {
                    asr.recognize(mic, Language.auto()).collect(render)
                } finally { controls.cancelAndJoin() }
            }
        }
    }
}
