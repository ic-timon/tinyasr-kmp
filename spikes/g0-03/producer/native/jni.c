#include <jni.h>
#include "g0stub.h"
JNIEXPORT jint JNICALL Java_spike_NativeCall_read(JNIEnv *env, jobject self) {
    (void)env;
    (void)self;
    return stub_value();
}
