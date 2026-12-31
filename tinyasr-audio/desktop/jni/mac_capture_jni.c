/* Apache-2.0. Actual foreground bridge, no callbacks enter JVM. */
#include <jni.h>
#include "mac_capture.h"
JNIEXPORT jint JNICALL Java_io_github_ictimon_tinyasr_audio_proposal_MacJni_version(JNIEnv *env,jobject self){
    (void)env;(void)self;return tc_version();
}
JNIEXPORT jlong JNICALL Java_io_github_ictimon_tinyasr_audio_proposal_MacJni_prepare(JNIEnv *env,jobject self,jintArray format){
    (void)self;
    if(!format || (*env)->GetArrayLength(env,format)!=2)return -TC_INVALID_ARGUMENT;
    tc_handle token=0;tc_mac_format info;
    tc_result r=tc_mac_prepare(&token,&info);
    if(r!=TC_OK)return -(jlong)r;
    jint values[2]={(jint)info.rate,(jint)info.channels};
    (*env)->SetIntArrayRegion(env,format,0,2,values);
    if((*env)->ExceptionCheck(env)){tc_result ignored;(void)tc_mac_close(token,&ignored);return -TC_DRIVER_ERROR;}
    return (jlong)token;
}
JNIEXPORT jint JNICALL Java_io_github_ictimon_tinyasr_audio_proposal_MacJni_start(JNIEnv *env,jobject self,jlong token){
    (void)env;(void)self;return tc_mac_start((tc_handle)token);
}
JNIEXPORT jint JNICALL Java_io_github_ictimon_tinyasr_audio_proposal_MacJni_read(JNIEnv *env,jobject self,jlong token,jfloatArray destination,jlongArray metadata){
    (void)self;
    if(!destination || !metadata || (*env)->GetArrayLength(env,metadata)!=2)return TC_INVALID_ARGUMENT;
    jlong zero[2]={0,0};(*env)->SetLongArrayRegion(env,metadata,0,2,zero);
    if((*env)->ExceptionCheck(env))return TC_INVALID_ARGUMENT;
    jsize capacity=(*env)->GetArrayLength(env,destination);
    if(capacity<=0 || capacity>TC_MAX_CALLBACK)return TC_INVALID_ARGUMENT;
    jfloat *values=(*env)->GetFloatArrayElements(env,destination,NULL);
    if(!values)return TC_NO_MEMORY;
    tc_packet packet;tc_result r=tc_mac_read((tc_handle)token,values,(uint32_t)capacity,&packet);
    (*env)->ReleaseFloatArrayElements(env,destination,values,r==TC_OK?0:JNI_ABORT);
    if((*env)->ExceptionCheck(env))return TC_INVALID_ARGUMENT;
    jlong result[2]={(jlong)packet.first_frame,(jlong)packet.frames};
    (*env)->SetLongArrayRegion(env,metadata,0,2,result);
    return r;
}
JNIEXPORT jint JNICALL Java_io_github_ictimon_tinyasr_audio_proposal_MacJni_status(JNIEnv *env,jobject self,jlong token){
    (void)env;(void)self;return tc_mac_status((tc_handle)token);
}
JNIEXPORT jint JNICALL Java_io_github_ictimon_tinyasr_audio_proposal_MacJni_seal(JNIEnv *env,jobject self,jlong token){
    (void)env;(void)self;return tc_mac_stop((tc_handle)token);
}
JNIEXPORT jint JNICALL Java_io_github_ictimon_tinyasr_audio_proposal_MacJni_abort(JNIEnv *env,jobject self,jlong token,jint reason){
    (void)env;(void)self;return tc_mac_abort((tc_handle)token,(tc_result)reason);
}
JNIEXPORT jint JNICALL Java_io_github_ictimon_tinyasr_audio_proposal_MacJni_close(JNIEnv *env,jobject self,jlong token,jintArray terminal){
    (void)self;
    if(!terminal || (*env)->GetArrayLength(env,terminal)!=1)return TC_INVALID_ARGUMENT;
    tc_result receipt;
    tc_result r=tc_mac_close((tc_handle)token,&receipt);
    jint value=(jint)receipt;(*env)->SetIntArrayRegion(env,terminal,0,1,&value);
    return r;
}
