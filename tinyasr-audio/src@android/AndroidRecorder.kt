package io.github.ictimon.tinyasr.audio

import android.annotation.TargetApi
import android.media.AudioFormat
import android.media.AudioRecord
import android.media.MediaRecorder
import android.os.Build

/** One recorder only, all calls owned by the structured IO worker. */
internal interface AndroidRecorder {
    fun start()
    fun read(destination: ShortArray): Int
    fun observedFault(): CaptureFault?
    fun stop()
    fun release()
}

internal fun openAndroidRecorder(): AndroidRecorder {
    // No fallback, preferred route, device enumeration, permission query or
    // service. The host has already explicitly authorized this foreground call.
    val min = AudioRecord.getMinBufferSize(16000, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT)
    if (min !in 1..262144) throw CaptureException(CaptureFault.Unsupported)
    val raw = try {
        AudioRecord.Builder()
            .setAudioSource(MediaRecorder.AudioSource.MIC)
            .setAudioFormat(AudioFormat.Builder().setSampleRate(16000)
                .setChannelMask(AudioFormat.CHANNEL_IN_MONO)
                .setEncoding(AudioFormat.ENCODING_PCM_16BIT).build())
            .setBufferSizeInBytes(maxOf(min, 6400))
            .build()
    } catch (_: IllegalArgumentException) {
        throw CaptureException(CaptureFault.Unsupported)
    } catch (_: UnsupportedOperationException) {
        throw CaptureException(CaptureFault.DeviceUnavailable)
    }
    try {
        if (raw.state != AudioRecord.STATE_INITIALIZED)
            throw CaptureException(CaptureFault.DeviceUnavailable)
        if (raw.sampleRate != 16000 || raw.channelCount != 1 ||
            raw.audioFormat != AudioFormat.ENCODING_PCM_16BIT)
            throw CaptureException(CaptureFault.Unsupported)
        return RecordPort(raw)
    } catch (failure: Throwable) {
        runCatching { raw.release() }.exceptionOrNull()?.let { if (it !== failure) failure.addSuppressed(it) }
        throw failure
    }
}

private class RecordPort(private val raw: AudioRecord) : AndroidRecorder {
    private var establishedRoute: Int? = null
    private var observedConfig = false
    override fun start() {
        raw.startRecording()
        if (raw.recordingState != AudioRecord.RECORDSTATE_RECORDING)
            throw CaptureException(CaptureFault.DeviceUnavailable)
    }
    override fun read(destination: ShortArray): Int {
        val n = raw.read(destination, 0, destination.size, AudioRecord.READ_NON_BLOCKING)
        if (n < 0) {
            // ERROR_DEAD_OBJECT is a literal (-6), also returned by newer OS
            // versions. A failed recorder is never recreated automatically.
            throw CaptureException(if (n == -6) CaptureFault.DeviceLost else CaptureFault.BackendFailure)
        }
        return n
    }

    override fun observedFault(): CaptureFault? {
        if (raw.recordingState != AudioRecord.RECORDSTATE_RECORDING) return CaptureFault.DeviceLost
        // API23 current recorder's route, not an inventory/default-device
        // query. Initial null may mean routing is not yet established.
        val route = raw.routedDevice?.id
        if (establishedRoute != null && route != establishedRoute) return CaptureFault.DeviceLost
        if (route != null) establishedRoute = route
        if (Build.VERSION.SDK_INT >= 29) {
            val config = Api29.observation(raw)
            if (config == null && observedConfig) return CaptureFault.DeviceLost
            if (config != null) {
                observedConfig = true
                if (config) return CaptureFault.PrivacyMuted
            }
        }
        return null
    }
    override fun stop() = raw.stop()
    override fun release() = raw.release()
}

// Isolate the API29 call from the API23 driver. A null configuration at
// initial establishment means not observed yet; do not infer mute from
// zeros, and do not fabricate data or retry after a detected fault.
@TargetApi(29)
private object Api29 {
    fun observation(record: AudioRecord): Boolean? = record.activeRecordingConfiguration?.isClientSilenced
}
