/* Apache-2.0. Compiled against scratch-only exact upstream miniaudio.
 * NO device/context initialization/start/enumeration in this translation
 * unit or synthetic harness. Future host-owned authorization must acquire
 * an explicit lifetime session lease, configure one backend only, verify
 * negotiated actual rate/channel count before starting, seal and stop/join
 * the device before releasing its userdata lease. This object is NOT
 * included in the synthetic C/JNI/Kotlin Native runnable test libraries. */
#include "capture_internal.h"
#include "miniaudio.h"

static void capture_data(ma_device *device, void *output, const void *input, ma_uint32 frames) {
    tc_session *session=device->pUserData;
    if (!session) return;
    /* No automatic format/rate/channel substitution or second resampling.
     * Host validates negotiation before start, callback also fails closed.
     * Integer hardware PCM -> f32 conversion is permitted, SRC/downmix not. */
    uint32_t channels=tc_callback_channels(session);
    uint32_t rate=tc_callback_rate(session);
    if (device->type!=ma_device_type_capture || output || !input ||
        device->capture.format!=ma_format_f32 || device->capture.channels!=channels ||
        device->sampleRate!=rate || device->capture.internalSampleRate!=rate ||
        device->capture.internalChannels!=channels || !frames || frames>TC_MAX_CALLBACK) {
        (void)tc_callback_fault(session,TC_INVALID_PCM);return;
    }
    (void)tc_capture_callback(session,tc_callback_next_frame(session),
                              input,frames*channels,frames);
}
static void notification(const ma_device_notification *event) {
    if (!event || !event->pDevice) return;
    tc_session *session=event->pDevice->pUserData;
    if (!session) return;
    switch(event->type) {
        case ma_device_notification_type_started: break;
        case ma_device_notification_type_stopped:
            tc_callback_unexpected_stop(session);break;
        case ma_device_notification_type_rerouted:
        case ma_device_notification_type_unlocked:
            (void)tc_callback_fault(session,TC_DEVICE_LOST);break;
        case ma_device_notification_type_interruption_began:
        case ma_device_notification_type_interruption_ended:
            (void)tc_callback_fault(session,TC_INTERRUPTED);break;
        default: (void)tc_callback_fault(session,TC_DEVICE_LOST);break;
    }
}

/* Compile-only type/API integration candidate. Merely preparing this config
 * does not activate a device. The one CoreAudio backend choice must be passed
 * explicitly by the future approved host; never use automatic fallback. */
ma_device_config tc_miniaudio_candidate_config(tc_session *session) {
    ma_device_config config=ma_device_config_init(ma_device_type_capture);
    config.capture.format=ma_format_f32;
    config.capture.channels=tc_callback_channels(session);
    config.sampleRate=tc_callback_rate(session);
    config.capture.shareMode=ma_share_mode_shared;
    config.noFixedSizedCallback=MA_TRUE;
    config.wasapi.noAutoConvertSRC=MA_TRUE;
    config.wasapi.noAutoStreamRouting=MA_TRUE;
    config.coreaudio.allowNominalSampleRateChange=MA_FALSE;
    config.dataCallback=capture_data;
    config.notificationCallback=notification;
    config.pUserData=session;
    return config;
}
ma_backend tc_miniaudio_candidate_backend(void) { return ma_backend_coreaudio; }
