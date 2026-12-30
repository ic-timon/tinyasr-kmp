/* Apache-2.0. Private pinned miniaudio CoreAudio context guard.
 * No global hook, no upstream mutation, no device property writes. */
#ifndef TINYASR_MAC_NO_DEVICE_WRITES_H
#define TINYASR_MAC_NO_DEVICE_WRITES_H
#include "miniaudio.h"
#include <CoreAudio/CoreAudio.h>
#include <stdbool.h>
static OSStatus tc_deny_device_property_write(AudioObjectID object,
        const AudioObjectPropertyAddress *address,UInt32 qualifier_size,
        const void *qualifier,UInt32 data_size,const void *data){
    (void)object;(void)address;(void)qualifier_size;(void)qualifier;(void)data_size;(void)data;
    return kAudioHardwareIllegalOperationError;
}
static inline bool tc_guard_device_writes(ma_context *context){
    if(!context || context->backend!=ma_backend_coreaudio || !context->coreaudio.AudioObjectSetPropertyData)return false;
    context->coreaudio.AudioObjectSetPropertyData=(ma_proc)tc_deny_device_property_write;
    return true;
}
static inline bool tc_device_writes_guarded(const ma_context *context){
    return context && context->backend==ma_backend_coreaudio &&
        context->coreaudio.AudioObjectSetPropertyData==(ma_proc)tc_deny_device_property_write;
}
#endif
