/* Apache-2.0. One-shot static Native host, no callbacks enter after settlement. */
#import "native_foreground_internal.h"
#include <string.h>
#include <pthread.h>
static tc_host_gate *active_gate;
static atomic_bool *active_stop;
static tc_host_permission active_permission;
static tc_native_task task;
static atomic_int cached_fault;
static int latch(int result){
    if(result!=TC_OK){int expected=TC_OK;(void)atomic_compare_exchange_strong(&cached_fault,&expected,result);}
    return atomic_load(&cached_fault);
}
int tc_native_cached_signal(void){
    return active_gate?latch(tc_host_reason(atomic_load(&active_gate->state))):TC_STALE;
}
int tc_native_observe_signal(void){
    int prior=tc_native_cached_signal();
    if(prior!=TC_OK)return prior;
    return latch(tc_host_check(active_gate,active_permission,NULL));
}
int tc_native_admit_signal(int phase){
    int prior=tc_native_cached_signal();
    if(prior!=TC_OK)return prior;
    if(active_stop && atomic_load(active_stop))return latch(TC_ABORTED);
    return latch(tc_host_admit(active_gate,(unsigned)phase,active_permission,NULL));
}
int tc_native_stop_requested(void){return active_stop && atomic_load(active_stop);}
void tc_native_note_phase(int phase){
    if(active_gate)tc_host_note_phase(active_gate,(unsigned)phase);
}
NSString *tc_native_foreground_run(tc_host_gate *gate,atomic_bool *stop,tc_host_permission permission){
    if(!task)return @"Native task unavailable; no capture attempted.";
    active_gate=gate;active_stop=stop;active_permission=permission;atomic_init(&cached_fault,TC_OK);
    char message[1024]={0};
    task(message,sizeof(message));
    message[sizeof(message)-1]=0;
    active_gate=NULL;active_stop=NULL;active_permission=NULL;
    return [NSString stringWithUTF8String:message]?:@"Native result unavailable; no successful capture.";
}
int tc_native_run_ui(tc_native_task callback){
    if(!callback || task)return 2;
    task=callback;
    int result=tc_native_ui_main();
    task=NULL;return result;
}

int tc_native_run_smoke(tc_native_task callback){
    if(!callback || task || active_gate)return 2;
    char result[128]={0};char *buffer=result;
    pthread_t origin=pthread_self();
    dispatch_semaphore_t done=dispatch_semaphore_create(0);
    dispatch_async(dispatch_get_global_queue(QOS_CLASS_USER_INITIATED,0),^{
        if(!pthread_equal(origin,pthread_self()))callback(buffer,128);
        dispatch_semaphore_signal(done);
    });
    // CLI smoke is externally bounded; retain stack buffer until worker
    // settles rather than returning into a possible late callback.
    dispatch_semaphore_wait(done,DISPATCH_TIME_FOREVER);
    result[sizeof(result)-1]=0;
    return strcmp(result,"PASS Native static invalid-token and synthetic task")==0?0:1;
}
