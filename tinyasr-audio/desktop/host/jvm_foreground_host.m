/* Apache-2.0. One-shot JNI Invocation API; no OS access on loading. */
#import "jvm_foreground_host.h"
#include <jni.h>
#include <stdlib.h>
#include <string.h>
#include <dlfcn.h>
#include <limits.h>
#ifndef TC_EXPECTED_JVM_PATH
#error "Host build must pin the local libjvm path"
#endif
static tc_host_gate *active_gate;
static atomic_bool *active_stop;
static tc_host_permission active_permission;
static atomic_int cached_fault;

static int latch(int result){
    if(result!=TC_OK){int expected=TC_OK;(void)atomic_compare_exchange_strong(&cached_fault,&expected,result);}
    return atomic_load(&cached_fault);
}
static jint cached(JNIEnv *env,jclass cls){
    (void)env;(void)cls;
    return active_gate?latch(tc_host_reason(atomic_load(&active_gate->state))):TC_STALE;
}
static jint observe(JNIEnv *env,jclass cls){
    jint prior=cached(env,cls);
    if(prior!=TC_OK)return prior;
    return latch(tc_host_check(active_gate,active_permission,NULL));
}
static jint admit(JNIEnv *env,jclass cls,jint phase){
    jint prior=cached(env,cls);
    if(prior!=TC_OK)return prior;
    if(active_stop && atomic_load(active_stop))return latch(TC_ABORTED);
    return latch(tc_host_admit(active_gate,(unsigned)phase,active_permission,NULL));
}
static jboolean stop_requested(JNIEnv *env,jclass cls){
    (void)env;(void)cls;return active_stop && atomic_load(active_stop)?JNI_TRUE:JNI_FALSE;
}
NSString *tc_jvm_preflight(void){
    /* Presence, including empty value, is rejected. Do not print contents,
     * modify user's environment or let Invocation parse ambient VM options. */
    if(getenv("JAVA_TOOL_OPTIONS") || getenv("_JAVA_OPTIONS") || getenv("JDK_JAVA_OPTIONS"))
        return @"Ambient JVM options present; JVM not created. No capture attempted.";
    Dl_info info;char actual[PATH_MAX];char expected[PATH_MAX];
    if(!dladdr((const void*)JNI_CreateJavaVM,&info) || !info.dli_fname ||
       !realpath(info.dli_fname,actual) || !realpath(TC_EXPECTED_JVM_PATH,expected) ||
       strcmp(actual,expected)!=0)
        return @"Local JVM identity mismatch; JVM not created. No capture attempted.";
    return nil;
}
static NSString *run_vm(NSString *resources,BOOL smoke){
    NSString *preflight=tc_jvm_preflight();
    if(preflight)return preflight;
    NSString *native=[resources stringByAppendingPathComponent:@"libtinyasr-mac-capture.dylib"];
    NSString *digest=[[NSString stringWithContentsOfFile:[resources stringByAppendingPathComponent:@"native.sha256"]
        encoding:NSUTF8StringEncoding error:NULL] stringByTrimmingCharactersInSet:NSCharacterSet.whitespaceAndNewlineCharacterSet];
    if(digest.length!=64)return @"Invalid local native digest receipt";
    if(setenv("TINYASR_MAC_CAPTURE_LIBRARY",native.fileSystemRepresentation,1)||
       setenv("TINYASR_MAC_CAPTURE_SHA256",digest.UTF8String,1))return @"Cannot configure isolated JVM artifact";
    NSArray *jars=@[@"audio-jvm.jar",@"core-contract-jvm.jar",@"kotlin-stdlib.jar",@"coroutines.jar",@"annotations.jar"];
    NSMutableArray *paths=[NSMutableArray array];
    for(NSString *name in jars)[paths addObject:[resources stringByAppendingPathComponent:name]];
    NSString *cp=[@"-Djava.class.path=" stringByAppendingString:[paths componentsJoinedByString:@":"]];
    JavaVMOption option={.optionString=(char*)cp.UTF8String};
    JavaVMInitArgs args={.version=JNI_VERSION_1_8,.nOptions=1,.options=&option,.ignoreUnrecognized=JNI_FALSE};
    JavaVM *vm=NULL;JNIEnv *env=NULL;
    if(JNI_CreateJavaVM(&vm,(void**)&env,&args)!=JNI_OK)return @"JVM creation failed; no capture result.";
    NSString *message=@"JVM host failure; no successful capture result.";
    jclass cls=(*env)->FindClass(env,"io/github/ictimon/tinyasr/audio/proposal/JvmForegroundHost");
    if(cls && !(*env)->ExceptionCheck(env)){
        JNINativeMethod methods[]={
            {"cachedSignal","()I",(void*)cached},{"observeSignal","()I",(void*)observe},
            {"admitSignal","(I)I",(void*)admit},{"stopRequested","()Z",(void*)stop_requested}};
        if((*env)->RegisterNatives(env,cls,methods,4)==JNI_OK){
            jmethodID method=(*env)->GetStaticMethodID(env,cls,smoke?"smoke":"run","()Ljava/lang/String;");
            if(method && !(*env)->ExceptionCheck(env)){
                jstring result=(jstring)(*env)->CallStaticObjectMethod(env,cls,method);
                if(result && !(*env)->ExceptionCheck(env)){
                    const char *utf=(*env)->GetStringUTFChars(env,result,NULL);
                    if(utf){message=[NSString stringWithUTF8String:utf];(*env)->ReleaseStringUTFChars(env,result,utf);}
                }
            }
        }
    }
    if((*env)->ExceptionCheck(env))(*env)->ExceptionClear(env);
    if((*vm)->DestroyJavaVM(vm)!=JNI_OK)return @"JVM release failed; no successful capture result.";
    return message;
}
NSString *tc_jvm_foreground_run(tc_host_gate *gate,atomic_bool *stop,tc_host_permission permission){
    active_gate=gate;active_stop=stop;active_permission=permission;atomic_init(&cached_fault,TC_OK);
    NSString *message=run_vm(NSBundle.mainBundle.resourcePath,NO);
    active_gate=NULL;active_stop=NULL;active_permission=NULL;
    return message;
}
#ifdef TC_JVM_SMOKE
int main(int argc,const char **argv){
    @autoreleasepool{
        if(argc!=2)return 2;
        NSString *result=run_vm([NSString stringWithUTF8String:argv[1]],YES);
        puts(result.UTF8String);
        return [result isEqualToString:@"PASS JVM embedded actual native invalid-token smoke"]?0:1;
    }
}
#endif
