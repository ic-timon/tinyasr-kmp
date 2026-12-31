/* Apache-2.0. Synthetic-only JNI control/worker bridge. No callback enters JVM. */
#include <jni.h>
#include <stdint.h>
#include "capture_bridge.h"

JNIEXPORT jint JNICALL Java_io_github_ictimon_tinyasr_audio_proposal_DesktopJni_version(JNIEnv *env,jobject self) {
    (void)env;(void)self;return tc_version();
}
JNIEXPORT jlong JNICALL Java_io_github_ictimon_tinyasr_audio_proposal_DesktopJni_create(JNIEnv *env,jobject self,
                jint rate,jint channels,jint capacity) {
    (void)env;(void)self;
    tc_handle token=0;
    tc_result r=tc_create_fake((uint32_t)rate,(uint32_t)channels,(uint32_t)capacity,&token);
    return r==TC_OK?(jlong)token:-(jlong)r;
}
JNIEXPORT jint JNICALL Java_io_github_ictimon_tinyasr_audio_proposal_DesktopJni_start(JNIEnv *env,jobject self,jlong token) {
    (void)env;(void)self;return tc_start((tc_handle)token);
}
JNIEXPORT jint JNICALL Java_io_github_ictimon_tinyasr_audio_proposal_DesktopJni_pushFake(JNIEnv *env,jobject self,
                jlong token,jlong first,jfloatArray samples,jint frames) {
    (void)self;
    /* Injected test control/worker only, not native callback. Bound VM copies. */
    if (!samples || frames<=0 || frames>TC_MAX_CALLBACK)
        return tc_fake_push((tc_handle)token,(uint64_t)first,NULL,0,0);
    jsize count=(*env)->GetArrayLength(env,samples);
    if (count<=0 || count>TC_MAX_CALLBACK*TC_MAX_CHANNELS)
        return tc_fake_push((tc_handle)token,(uint64_t)first,NULL,0,0);
    jfloat *values=(*env)->GetFloatArrayElements(env,samples,NULL);
    if (!values) return TC_NO_MEMORY;
    tc_result r=tc_fake_push((tc_handle)token,(uint64_t)first,values,(uint32_t)count,(uint32_t)frames);
    (*env)->ReleaseFloatArrayElements(env,samples,values,JNI_ABORT);
    return r;
}
JNIEXPORT jint JNICALL Java_io_github_ictimon_tinyasr_audio_proposal_DesktopJni_read(JNIEnv *env,jobject self,
                jlong token,jfloatArray destination,jlongArray metadata) {
    (void)self;
    if (!destination || !metadata || (*env)->GetArrayLength(env,metadata)!=2) return TC_INVALID_ARGUMENT;
    jlong empty[2]={0,0};
    (*env)->SetLongArrayRegion(env,metadata,0,2,empty);
    if ((*env)->ExceptionCheck(env)) return TC_INVALID_ARGUMENT;
    jsize capacity=(*env)->GetArrayLength(env,destination);
    if (capacity<=0 || capacity>TC_MAX_CALLBACK) return TC_INVALID_ARGUMENT;
    /* GetFloatArrayElements is worker-only and may copy. Never hold a
     * PrimitiveArrayCritical across registry admission or producer release. */
    jfloat *values=(*env)->GetFloatArrayElements(env,destination,NULL);
    if (!values) return TC_NO_MEMORY;
    tc_packet p;
    tc_result r=tc_read((tc_handle)token,values,(uint32_t)capacity,&p);
    (*env)->ReleaseFloatArrayElements(env,destination,values,r==TC_OK?0:JNI_ABORT);
    if ((*env)->ExceptionCheck(env)) return TC_INVALID_ARGUMENT;
    jlong result[2]={(jlong)p.first_frame,(jlong)p.frames};
    (*env)->SetLongArrayRegion(env,metadata,0,2,result);
    return r;
}
JNIEXPORT jint JNICALL Java_io_github_ictimon_tinyasr_audio_proposal_DesktopJni_status(JNIEnv *env,jobject self,jlong token) {
    (void)env;(void)self;return tc_status((tc_handle)token);
}
JNIEXPORT jint JNICALL Java_io_github_ictimon_tinyasr_audio_proposal_DesktopJni_seal(JNIEnv *env,jobject self,jlong token) {
    (void)env;(void)self;return tc_seal((tc_handle)token);
}
JNIEXPORT jint JNICALL Java_io_github_ictimon_tinyasr_audio_proposal_DesktopJni_abort(JNIEnv *env,jobject self,jlong token,jint reason) {
    (void)env;(void)self;return tc_abort((tc_handle)token,(tc_result)reason);
}
JNIEXPORT jint JNICALL Java_io_github_ictimon_tinyasr_audio_proposal_DesktopJni_close(JNIEnv *env,jobject self,jlong token,jintArray terminal) {
    (void)self;
    if (!terminal || (*env)->GetArrayLength(env,terminal)!=1) return TC_INVALID_ARGUMENT;
    tc_result receipt;
    tc_result r=tc_close((tc_handle)token,&receipt);
    jint value=(jint)receipt;
    (*env)->SetIntArrayRegion(env,terminal,0,1,&value);
    return r;
}
