/* Apache-2.0. Real CoreAudio driver. No functions called on load. */
#include "mac_driver.h"
#include "miniaudio.h"
#include "mac_no_device_writes.h"
#include <CoreAudio/CoreAudio.h>
#include <CoreFoundation/CoreFoundation.h>
#include <stdlib.h>
#include <stdbool.h>
#include <stdatomic.h>

struct tc_mac_driver {
    ma_context context;
    ma_device device;
    AudioObjectID selected;
    tc_mac_format format;
    _Atomic(tc_session *) session;
    _Atomic int pending;
    bool started;
    UInt32 period;
};
static bool get_u32(AudioObjectID object,AudioObjectPropertySelector selector,
                    AudioObjectPropertyScope scope,AudioObjectPropertyElement element,UInt32 *out){
    AudioObjectPropertyAddress a={selector,scope,element};
    UInt32 size=sizeof(*out);
    return AudioObjectGetPropertyData(object,&a,0,NULL,&size,out)==noErr && size==sizeof(*out);
}
static bool default_input(AudioObjectID *out){
    return get_u32(kAudioObjectSystemObject,kAudioHardwarePropertyDefaultInputDevice,
                   kAudioObjectPropertyScopeGlobal,kAudioObjectPropertyElementMain,out) &&
           *out!=kAudioObjectUnknown;
}
static bool device_uid(AudioObjectID object,ma_device_id *id){
    AudioObjectPropertyAddress a={kAudioDevicePropertyDeviceUID,kAudioObjectPropertyScopeGlobal,
                                  kAudioObjectPropertyElementMain};
    CFStringRef uid=NULL;UInt32 size=sizeof(uid);
    if(AudioObjectGetPropertyData(object,&a,0,NULL,&size,&uid)!=noErr || !uid)return false;
    bool ok=CFStringGetCString(uid,id->coreaudio,sizeof(id->coreaudio),kCFStringEncodingUTF8);
    CFRelease(uid);return ok;
}
static tc_result muted(tc_mac_driver *d){
    /* Some drivers do not expose mute. Unknown is not proof of unmuted and
     * zero-valued samples are never treated as a permission/mute diagnosis. */
    for(UInt32 ch=0;ch<=d->format.channels;ch++){
        AudioObjectPropertyAddress a={kAudioDevicePropertyMute,kAudioDevicePropertyScopeInput,ch};
        if(!AudioObjectHasProperty(d->selected,&a))continue;
        UInt32 value=0;
        if(!get_u32(d->selected,a.mSelector,a.mScope,a.mElement,&value))return TC_DRIVER_ERROR;
        if(value)return TC_PRIVACY_MUTED;
    }
    return TC_OK;
}
static tc_result fault(tc_mac_driver *d,tc_result reason){
    int expected=TC_OK;
    (void)atomic_compare_exchange_strong(&d->pending,&expected,reason);
    tc_session *s=atomic_load(&d->session);
    if(s)(void)tc_callback_fault(s,(tc_result)atomic_load(&d->pending));
    return (tc_result)atomic_load(&d->pending);
}
static void data(ma_device *device,void *output,const void *input,ma_uint32 frames){
    tc_mac_driver *d=device->pUserData;
    tc_session *s=atomic_load(&d->session);
    if(!s)return;
    uint32_t rate=tc_callback_rate(s), channels=tc_callback_channels(s);
    if(output || !input || device->type!=ma_device_type_capture ||
       device->capture.format!=ma_format_f32 || device->capture.channels!=channels ||
       device->capture.internalChannels!=channels || device->sampleRate!=rate ||
       device->capture.internalSampleRate!=rate || !frames || frames>TC_MAX_CALLBACK){
        (void)fault(d,TC_INVALID_PCM);return;
    }
    (void)tc_capture_callback(s,tc_callback_next_frame(s),input,frames*channels,frames);
}
static void notification(const ma_device_notification *event){
    if(!event || !event->pDevice)return;
    tc_mac_driver *d=event->pDevice->pUserData;
    tc_session *s=atomic_load(&d->session);
    switch(event->type){
        case ma_device_notification_type_started:break;
        case ma_device_notification_type_stopped:
            if(s)tc_callback_unexpected_stop(s);
            else (void)fault(d,TC_DEVICE_LOST);
            break;
        case ma_device_notification_type_interruption_began:
        case ma_device_notification_type_interruption_ended:(void)fault(d,TC_INTERRUPTED);break;
        default:(void)fault(d,TC_DEVICE_LOST);break;
    }
}
static tc_result ma_error(ma_result r){
    if(r==MA_ACCESS_DENIED)return TC_PERMISSION_DENIED;
    if(r==MA_NO_DEVICE)return TC_DEVICE_UNAVAILABLE;
    if(r==MA_OUT_OF_MEMORY)return TC_NO_MEMORY;
    return TC_DRIVER_ERROR;
}
tc_result tc_driver_open(tc_mac_driver **out,tc_mac_format *format){
    *out=NULL;*format=(tc_mac_format){0,0};
    tc_mac_driver *d=calloc(1,sizeof(*d));
    if(!d)return TC_NO_MEMORY;
    atomic_init(&d->session,NULL);atomic_init(&d->pending,TC_OK);
    if(!atomic_is_lock_free(&d->session)||!atomic_is_lock_free(&d->pending)){
        free(d);return TC_UNSUPPORTED;
    }
    ma_device_id id={0};
    if(!default_input(&d->selected) || !device_uid(d->selected,&id)){
        free(d);return TC_DEVICE_UNAVAILABLE;
    }
    ma_device_config c=ma_device_config_init(ma_device_type_capture);
    c.capture.pDeviceID=&id; /* Explicit UID prevents miniaudio automatic default-device reroute. */
    c.capture.format=ma_format_f32;c.capture.channels=0;c.sampleRate=0;
    c.capture.shareMode=ma_share_mode_shared;c.noFixedSizedCallback=MA_TRUE;
    c.coreaudio.allowNominalSampleRateChange=MA_FALSE;
    c.dataCallback=data;c.notificationCallback=notification;c.pUserData=d;
    ma_backend backend=ma_backend_coreaudio;
    ma_result mr=ma_context_init(&backend,1,NULL,&d->context);
    if(mr!=MA_SUCCESS){free(d);return ma_error(mr);}
    /* The pinned desktop context init only resolves APIs/registers device
     * tracking; both device-wide setter call sites occur during device
     * configuration. Replace the private context proc BEFORE device init.
     * Pinned buffer setter ignores denied result and reads current period. */
    if(!tc_guard_device_writes(&d->context)){
        (void)ma_context_uninit(&d->context);free(d);return TC_UNSUPPORTED;
    }
    mr=ma_device_init(&d->context,&c,&d->device);
    if(mr!=MA_SUCCESS){(void)ma_context_uninit(&d->context);free(d);return ma_error(mr);}
    d->format=(tc_mac_format){d->device.sampleRate,d->device.capture.channels};
    tc_result r=TC_OK;
    if(d->device.pContext!=&d->context || d->device.isOwnerOfContext ||
       !tc_device_writes_guarded(&d->context) ||
       d->device.coreaudio.isDefaultCaptureDevice ||
       d->device.coreaudio.deviceObjectIDCapture!=d->selected ||
       d->device.capture.format!=ma_format_f32 ||
       d->format.channels!=d->device.capture.internalChannels ||
       d->format.rate!=d->device.capture.internalSampleRate ||
       !(d->format.rate==16000 || d->format.rate==44100 || d->format.rate==48000) ||
       !d->format.channels || d->format.channels>TC_MAX_CHANNELS)r=TC_UNSUPPORTED;
    if(r==TC_OK && (!get_u32(d->selected,kAudioDevicePropertyBufferFrameSize,
            kAudioObjectPropertyScopeInput,kAudioObjectPropertyElementMain,&d->period) ||
            !d->period || d->period>TC_MAX_CALLBACK ||
            d->device.capture.internalPeriodSizeInFrames!=d->period))r=TC_UNSUPPORTED;
    if(r==TC_OK)r=tc_driver_observe(d);
    if(r!=TC_OK){ma_device_uninit(&d->device);(void)ma_context_uninit(&d->context);free(d);return r;}
    *out=d;*format=d->format;return TC_OK;
}
tc_result tc_driver_start(tc_mac_driver *d,tc_session *s){
    atomic_store(&d->session,s);
    tc_result r=tc_driver_observe(d);
    if(r!=TC_OK)return r;
    ma_result mr=ma_device_start(&d->device);
    if(mr!=MA_SUCCESS)return ma_error(mr);
    d->started=true;
    return tc_driver_observe(d);
}
tc_result tc_driver_observe(tc_mac_driver *d){
    int pending=atomic_load(&d->pending);
    if(pending!=TC_OK)return (tc_result)pending;
    AudioObjectID input=0;UInt32 alive=0;
    if(!default_input(&input) || input!=d->selected ||
       !get_u32(d->selected,kAudioDevicePropertyDeviceIsAlive,kAudioObjectPropertyScopeGlobal,
                kAudioObjectPropertyElementMain,&alive) || !alive)return fault(d,TC_DEVICE_LOST);
    UInt32 period=0;
    if(!tc_device_writes_guarded(&d->context) ||
       !get_u32(d->selected,kAudioDevicePropertyBufferFrameSize,kAudioObjectPropertyScopeInput,
                kAudioObjectPropertyElementMain,&period) || period!=d->period)return fault(d,TC_DEVICE_LOST);
    tc_result mute=muted(d);
    if(mute!=TC_OK)return fault(d,mute);
    if(d->started && ma_device_get_state(&d->device)!=ma_device_state_started)
        return fault(d,TC_DEVICE_LOST);
    return TC_OK;
}
tc_result tc_driver_release(tc_mac_driver *d,bool healthy_stop){
    tc_result r=TC_OK;
    /* Pinned ma_device_uninit avoids explicit stop after backend desync
     * (sleep/route/fault) because waiting stopEvent can deadlock. Only a
     * normal, freshly observed healthy stop may attempt explicit stop.
     * That observation is not a proof of later driver responsiveness. */
    if(healthy_stop && d->started && tc_driver_observe(d)==TC_OK &&
       ma_device_stop(&d->device)!=MA_SUCCESS)r=TC_DRIVER_ERROR;
    ma_device_uninit(&d->device);
    if(ma_context_uninit(&d->context)!=MA_SUCCESS)r=TC_DRIVER_ERROR;
    atomic_store(&d->session,NULL);
    free(d);return r;
}
