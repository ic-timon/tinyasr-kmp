/* Apache-2.0. Inert contexts: no context initialization or AudioObject calls. */
#define MINIAUDIO_IMPLEMENTATION
#include "mac_no_device_writes.h"
#include <assert.h>
#include <stdio.h>
#include <string.h>
typedef OSStatus (*setter)(AudioObjectID,const AudioObjectPropertyAddress*,UInt32,const void*,UInt32,const void*);
static unsigned attempted,reads;
static bool fail_read;
static UInt32 current_period=256;
static OSStatus fake_getter(AudioObjectID object,const AudioObjectPropertyAddress *address,
        UInt32 qualifier_size,const void *qualifier,UInt32 *size,void *data){
    (void)object;(void)qualifier_size;(void)qualifier;reads++;
    if(address->mSelector==kAudioDevicePropertyBufferFrameSizeRange){
        AudioValueRange range={64,4096};assert(*size==sizeof(range));memcpy(data,&range,sizeof(range));return noErr;
    }
    if(address->mSelector==kAudioDevicePropertyBufferFrameSize && !fail_read){
        assert(*size==sizeof(current_period));memcpy(data,&current_period,sizeof(current_period));return noErr;
    }
    return kAudioHardwareIllegalOperationError;
}
static OSStatus fake_setter(AudioObjectID object,const AudioObjectPropertyAddress *address,
        UInt32 qualifier_size,const void *qualifier,UInt32 data_size,const void *data){
    (void)object;(void)address;(void)qualifier_size;(void)qualifier;(void)data_size;(void)data;
    attempted++;return noErr;
}
int main(void){
    ma_context private_context={0},other_context={0};
    private_context.backend=other_context.backend=ma_backend_coreaudio;
    assert(!tc_guard_device_writes(&private_context));
    private_context.coreaudio.AudioObjectSetPropertyData=(ma_proc)fake_setter;
    other_context.coreaudio.AudioObjectSetPropertyData=(ma_proc)fake_setter;
    assert(tc_guard_device_writes(&private_context));
    assert(tc_device_writes_guarded(&private_context) && !tc_device_writes_guarded(&other_context));
    UInt32 value=512;
    AudioObjectPropertyAddress address={kAudioDevicePropertyBufferFrameSize,kAudioObjectPropertyScopeInput,kAudioObjectPropertyElementMain};
    setter function=(setter)private_context.coreaudio.AudioObjectSetPropertyData;
    assert(function(0,&address,0,NULL,sizeof(value),&value)==kAudioHardwareIllegalOperationError);
    address.mSelector=kAudioDevicePropertyNominalSampleRate;
    assert(function(0,&address,0,NULL,sizeof(value),&value)==kAudioHardwareIllegalOperationError);
    address.mSelector=kAudioDevicePropertyMute;
    assert(function(0,&address,0,NULL,sizeof(value),&value)==kAudioHardwareIllegalOperationError);
    assert(attempted==0 && other_context.coreaudio.AudioObjectSetPropertyData==(ma_proc)fake_setter);
    // Exact pinned upstream helper (implementation in this inert test TU)
    // attempts the denied setter, then reads existing period through our
    // fake getter. No context initialization and no CoreAudio calls.
    private_context.coreaudio.AudioObjectGetPropertyData=(ma_proc)fake_getter;
    ma_uint32 requested=512;
    assert(ma_set_AudioObject_buffer_size_in_frames(&private_context,0,ma_device_type_capture,&requested)==MA_SUCCESS);
    assert(requested==current_period && reads==2 && attempted==0);
    fail_read=true;requested=1024;
    assert(ma_set_AudioObject_buffer_size_in_frames(&private_context,0,ma_device_type_capture,&requested)!=MA_SUCCESS);
    assert(reads==4 && attempted==0);
    puts("PASS exact private-context device property write guard denies buffer/rate/mute, no global hook or OS calls");
    return 0;
}
