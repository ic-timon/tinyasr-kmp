# JNI names exported by production bridge.c; no package-wide keep.
-keepclasseswithmembers,allowoptimization class io.github.ictimon.tinyasr.internal.jni.JniBindings {
    native <methods>;
}
# C FindClass/ThrowNew uses these names and their one-string constructors.
-keep,allowoptimization class io.github.ictimon.tinyasr.internal.jni.NativeProtocolException {
    public <init>(java.lang.String);
}
-keep,allowoptimization class io.github.ictimon.tinyasr.internal.jni.NativeLimitException {
    public <init>(java.lang.String);
}
