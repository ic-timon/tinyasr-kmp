/* Apache-2.0. Explicit local PulseAudio capture only. No calls on load. */
#include "mac_driver.h" /* Reviewed common desktop owner/ring protocol. */
#include "miniaudio.h"
#include <pulse/pulseaudio.h>
#include <sys/stat.h>
#include <unistd.h>
#include <stdio.h>
#include <stdlib.h>
#include <string.h>
#include <stdatomic.h>

struct tc_mac_driver {
    ma_context context;
    ma_device device;
    ma_device_id id;
    tc_mac_format format;
    _Atomic(tc_session *) session;
    _Atomic int pending;
    bool started;
};

typedef struct { char name[sizeof(((ma_device_id *)0)->pulse)]; bool valid; } source_name;
typedef struct { const char *expected; bool valid, muted, monitor; } source_state;
static void server_info(pa_context *c,const pa_server_info *info,void *user) {
    (void)c;source_name *s=user;
    if(info && info->default_source_name && strlen(info->default_source_name)<sizeof(s->name)){
        strcpy(s->name,info->default_source_name);s->valid=s->name[0]!=0;
    }
}
static void source_info(pa_context *c,const pa_source_info *info,int end,void *user) {
    (void)c;source_state *s=user;
    if(end==0 && info && info->name && strcmp(info->name,s->expected)==0){
        s->valid=true;s->muted=info->mute!=0;s->monitor=info->monitor_of_sink!=PA_INVALID_INDEX;
    }
}
/* These are the pinned miniaudio Pulse context's control-only mainloop
 * and connection; never use the independent device callback mainloop. */
static bool wait_op(tc_mac_driver *d,pa_operation *op) {
    if(!op)return false;
    pa_mainloop *loop=d->context.pulse.pMainLoop;
    bool ok=true;
    while(pa_operation_get_state(op)==PA_OPERATION_RUNNING){
        if(pa_mainloop_iterate(loop,1,NULL)<0){ok=false;break;}
    }
    ok=ok && pa_operation_get_state(op)==PA_OPERATION_DONE;
    if(!ok)pa_operation_cancel(op);
    pa_operation_unref(op);return ok;
}
static bool get_default(tc_mac_driver *d,source_name *name) {
    *name=(source_name){0};
    return wait_op(d,pa_context_get_server_info(d->context.pulse.pPulseContext,server_info,name)) && name->valid;
}
static tc_result inspect_source(tc_mac_driver *d) {
    source_name selected;
    if(!get_default(d,&selected) || strcmp(selected.name,d->id.pulse)!=0)return TC_DEVICE_LOST;
    source_state state={.expected=d->id.pulse};
    if(!wait_op(d,pa_context_get_source_info_by_name(d->context.pulse.pPulseContext,d->id.pulse,source_info,&state)) || !state.valid)
        return TC_DEVICE_LOST;
    if(state.monitor)return TC_UNSUPPORTED; /* never capture playback monitor */
    if(state.muted)return TC_PRIVACY_MUTED;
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
    tc_mac_driver *d=device->pUserData;tc_session *s=atomic_load(&d->session);
    if(!s)return;
    uint32_t rate=tc_callback_rate(s),channels=tc_callback_channels(s);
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
    tc_mac_driver *d=event->pDevice->pUserData;tc_session *s=atomic_load(&d->session);
    switch(event->type){
        case ma_device_notification_type_started:break;
        case ma_device_notification_type_stopped:
            if(s)tc_callback_unexpected_stop(s);else (void)fault(d,TC_DEVICE_LOST);break;
        case ma_device_notification_type_interruption_began:
        case ma_device_notification_type_interruption_ended:(void)fault(d,TC_INTERRUPTED);break;
        default:(void)fault(d,TC_DEVICE_LOST);break;
    }
}
static tc_result ma_error(ma_result r){
    if(r==MA_ACCESS_DENIED)return TC_PERMISSION_DENIED;
    if(r==MA_NO_DEVICE || r==MA_NO_BACKEND)return TC_DEVICE_UNAVAILABLE;
    if(r==MA_OUT_OF_MEMORY)return TC_NO_MEMORY;
    return TC_DRIVER_ERROR;
}
/* Only the normal per-user Unix socket. No PULSE_SERVER discovery,
 * TCP endpoint, autospawn, ALSA/null fallback or loopback. */
static bool local_server(char out[128]){
    char runtime[80],pulse[96],socket[112];
    unsigned long uid=(unsigned long)geteuid();
    if(snprintf(runtime,sizeof(runtime),"/run/user/%lu",uid)>=(int)sizeof(runtime) ||
       snprintf(pulse,sizeof(pulse),"%s/pulse",runtime)>=(int)sizeof(pulse) ||
       snprintf(socket,sizeof(socket),"%s/native",pulse)>=(int)sizeof(socket))return false;
    struct stat st;
    if(lstat(runtime,&st)!=0 || !S_ISDIR(st.st_mode) || st.st_uid!=geteuid() || (st.st_mode&077)!=0)return false;
    if(lstat(pulse,&st)!=0 || !S_ISDIR(st.st_mode) || st.st_uid!=geteuid() || (st.st_mode&022)!=0)return false;
    if(lstat(socket,&st)!=0 || !S_ISSOCK(st.st_mode) || st.st_uid!=geteuid())return false;
    return snprintf(out,128,"unix:%s",socket)<128;
}
tc_result tc_driver_open(tc_mac_driver **out,tc_mac_format *format){
    *out=NULL;*format=(tc_mac_format){0,0};
    char server[128];
    if(!local_server(server))return TC_DEVICE_UNAVAILABLE;
    tc_mac_driver *d=calloc(1,sizeof(*d));if(!d)return TC_NO_MEMORY;
    atomic_init(&d->session,NULL);atomic_init(&d->pending,TC_OK);
    if(!atomic_is_lock_free(&d->session)||!atomic_is_lock_free(&d->pending)){free(d);return TC_UNSUPPORTED;}
    ma_context_config cc=ma_context_config_init();
    cc.pulse.tryAutoSpawn=MA_FALSE;cc.pulse.pServerName=server;
    ma_backend backend=ma_backend_pulseaudio;
    ma_result mr=ma_context_init(&backend,1,&cc,&d->context);
    if(mr!=MA_SUCCESS){free(d);return ma_error(mr);}
    source_name selected;
    tc_result r=TC_DEVICE_UNAVAILABLE;
    if(!get_default(d,&selected))goto fail_context;
    strcpy(d->id.pulse,selected.name);
    r=inspect_source(d);if(r!=TC_OK)goto fail_context;
    ma_device_config c=ma_device_config_init(ma_device_type_capture);
    c.capture.pDeviceID=&d->id;c.capture.format=ma_format_f32;
    c.capture.channels=0;c.sampleRate=0;c.capture.shareMode=ma_share_mode_shared;
    c.noFixedSizedCallback=MA_TRUE;c.dataCallback=data;c.notificationCallback=notification;c.pUserData=d;
    mr=ma_device_init(&d->context,&c,&d->device);
    if(mr!=MA_SUCCESS){r=ma_error(mr);goto fail_context;}
    d->format=(tc_mac_format){d->device.sampleRate,d->device.capture.channels};
    r=TC_UNSUPPORTED;
    if(d->device.capture.format!=ma_format_f32 || d->format.channels!=d->device.capture.internalChannels ||
       d->format.rate!=d->device.capture.internalSampleRate || !d->format.channels ||
       d->format.channels>TC_MAX_CHANNELS || !(d->format.rate==16000 || d->format.rate==44100 || d->format.rate==48000) ||
       !d->device.capture.internalPeriodSizeInFrames || d->device.capture.internalPeriodSizeInFrames>TC_MAX_CALLBACK)goto fail_device;
    r=tc_driver_observe(d);if(r!=TC_OK)goto fail_device;
    *out=d;*format=d->format;return TC_OK;
fail_device:ma_device_uninit(&d->device);
fail_context:(void)ma_context_uninit(&d->context);free(d);return r;
}
tc_result tc_driver_observe(tc_mac_driver *d){
    int pending=atomic_load(&d->pending);if(pending!=TC_OK)return (tc_result)pending;
    tc_result r=inspect_source(d);
    if(r!=TC_OK)return fault(d,r==TC_UNSUPPORTED?TC_DEVICE_LOST:r);
    if(d->started && ma_device_get_state(&d->device)!=ma_device_state_started)return fault(d,TC_DEVICE_LOST);
    return TC_OK;
}
tc_result tc_driver_start(tc_mac_driver *d,tc_session *s){
    atomic_store(&d->session,s);
    tc_result r=tc_driver_observe(d);if(r!=TC_OK)return r;
    ma_result mr=ma_device_start(&d->device);if(mr!=MA_SUCCESS)return ma_error(mr);
    d->started=true;return tc_driver_observe(d);
}
tc_result tc_driver_release(tc_mac_driver *d,bool healthy_stop){
    tc_result r=TC_OK;
    if(healthy_stop && d->started && tc_driver_observe(d)==TC_OK && ma_device_stop(&d->device)!=MA_SUCCESS)r=TC_DRIVER_ERROR;
    ma_device_uninit(&d->device);
    if(ma_context_uninit(&d->context)!=MA_SUCCESS)r=TC_DRIVER_ERROR;
    atomic_store(&d->session,NULL);free(d);return r;
}
