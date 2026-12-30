/* Apache-2.0. Exact ownership wrapper with injected inert driver; no OS APIs. */
#include "mac_driver.h"
#include <assert.h>
#include <pthread.h>
#include <stdatomic.h>
#include <sched.h>
#include <stdbool.h>
#include <stdio.h>
#include <stdlib.h>

struct tc_mac_driver {tc_session *s;};
static unsigned opened,released,started,healthy_stops,disposals;
static tc_result fail_open,fail_start,fail_observe,fail_release;
static pthread_mutex_t gate=PTHREAD_MUTEX_INITIALIZER;
static pthread_cond_t cond=PTHREAD_COND_INITIALIZER;
static bool hold_release,release_entered,release_continue;
tc_result tc_driver_open(tc_mac_driver **out,tc_mac_format *format){
    *out=NULL; *format=(tc_mac_format){0,0};
    if(fail_open)return fail_open;
    *out=calloc(1,sizeof(**out));assert(*out);*format=(tc_mac_format){48000,1};opened++;
    return TC_OK;
}
tc_result tc_driver_start(tc_mac_driver *d,tc_session *s){
    d->s=s;started++;
    if(fail_start)return fail_start;
    const float a[]={.25f,-.5f};assert(tc_capture_callback(s,0,a,2,2)==TC_OK);
    return TC_OK;
}
tc_result tc_driver_observe(tc_mac_driver *d){assert(d);return fail_observe;}
tc_result tc_driver_release(tc_mac_driver *d,bool healthy_stop){
    if(healthy_stop)healthy_stops++;else disposals++;
    /* Receiver remains alive until simulated physical release finishes.
     * Stop/abort must already prevent new samples. */
    if(d->s){
        const float a[]={.8f};
        assert(tc_capture_callback(d->s,2,a,1,1)!=TC_OK);
    }
    pthread_mutex_lock(&gate);
    if(hold_release){release_entered=true;pthread_cond_signal(&cond);
        while(!release_continue)pthread_cond_wait(&cond,&gate);}
    pthread_mutex_unlock(&gate);
    released++;free(d);return fail_release;
}
static tc_handle prepare(void){
    tc_handle h=0;tc_mac_format format;
    assert(tc_mac_prepare(&h,&format)==TC_OK && h>=(UINT64_C(1)<<62) &&
           format.rate==48000 && format.channels==1);
    assert(tc_status(h)==TC_STALE);
    return h;
}
typedef struct StopRace {
    tc_handle h;
    atomic_bool close_entered,close_done,stop_done;
    tc_result stop,close,receipt;
} StopRace;
static void *stop_thread(void *arg){
    StopRace *r=arg;r->stop=tc_mac_stop(r->h);atomic_store(&r->stop_done,true);return NULL;
}
static void *close_thread(void *arg){
    StopRace *r=arg;atomic_store(&r->close_entered,true);
    r->close=tc_mac_close(r->h,&r->receipt);atomic_store(&r->close_done,true);return NULL;
}
static void stop_close_race(void){
    StopRace r={.h=prepare()};atomic_init(&r.close_entered,false);
    atomic_init(&r.close_done,false);atomic_init(&r.stop_done,false);
    assert(tc_mac_start(r.h)==TC_OK);
    pthread_mutex_lock(&gate);hold_release=true;release_entered=false;release_continue=false;
    pthread_mutex_unlock(&gate);
    pthread_t stop,close;
    assert(pthread_create(&stop,NULL,stop_thread,&r)==0);
    pthread_mutex_lock(&gate);while(!release_entered)pthread_cond_wait(&cond,&gate);
    pthread_mutex_unlock(&gate);
    assert(!atomic_load(&r.stop_done));
    assert(pthread_create(&close,NULL,close_thread,&r)==0);
    while(!atomic_load(&r.close_entered))sched_yield();
    assert(!atomic_load(&r.close_done));
    pthread_mutex_lock(&gate);release_continue=true;hold_release=false;pthread_cond_signal(&cond);
    pthread_mutex_unlock(&gate);
    assert(pthread_join(stop,NULL)==0 && pthread_join(close,NULL)==0);
    // Close cannot claim DRAINED when the final data was never consumed.
    assert(r.stop==TC_STOPPED && r.close==TC_OK && r.receipt==TC_ABORTED);
    assert(tc_mac_status(r.h)==TC_STALE && opened==released);
}
int main(void){
    tc_result receipt;tc_packet p;float out[2];tc_handle h=0;tc_mac_format format;
    assert(tc_mac_start(0)==TC_STALE && tc_mac_close(0,&receipt)==TC_STALE);
    assert(opened==0 && released==0);
    fail_open=TC_PERMISSION_DENIED;
    assert(tc_mac_prepare(&h,&format)==TC_PERMISSION_DENIED && h==0);
    fail_open=TC_OK;
    h=prepare();
    tc_handle other=1;
    assert(tc_mac_prepare(&other,&format)==TC_LIMIT && other==0);
    assert(tc_mac_close(h,&receipt)==TC_OK && receipt==TC_ABORTED);
    assert(opened==released && started==0 && healthy_stops==0 && disposals==1);
    h=prepare();
    assert(tc_mac_start(h)==TC_OK && tc_mac_start(h)==TC_BAD_STATE);
    assert(tc_mac_stop(h)==TC_STOPPED && opened==released && healthy_stops==1);
    assert(tc_mac_read(h,out,2,&p)==TC_OK && p.frames==2 && p.first_frame==0);
    assert(out[0]==.25f && out[1]==-.5f && tc_mac_status(h)==TC_DRAINED);
    assert(tc_mac_close(h,&receipt)==TC_OK && receipt==TC_DRAINED);
    assert(tc_mac_close(h,&receipt)==TC_STALE);
    h=prepare();
    fail_start=TC_DRIVER_ERROR;
    assert(tc_mac_start(h)==TC_DRIVER_ERROR && opened==released && healthy_stops==1);
    assert(tc_mac_close(h,&receipt)==TC_OK && receipt==TC_DRIVER_ERROR);
    fail_start=TC_OK;
    const tc_result faults[]={TC_DEVICE_LOST,TC_PRIVACY_MUTED,TC_INTERRUPTED,TC_PERMISSION_REVOKED};
    for(unsigned i=0;i<sizeof(faults)/sizeof(faults[0]);i++){
        h=prepare();assert(tc_mac_start(h)==TC_OK);fail_observe=faults[i];
        assert(tc_mac_status(h)==faults[i] && opened==released && healthy_stops==1);
        assert(tc_mac_read(h,out,2,&p)==faults[i] && p.frames==0);
        assert(tc_mac_close(h,&receipt)==TC_OK && receipt==faults[i]);fail_observe=TC_OK;
    }
    /* A real worker may consume useful PCM before a fault. The remaining
     * packet must never be returned, cancellation cannot overwrite the
     * sticky fault, release is exactly once, and the old token is stale. */
    h=prepare();assert(tc_mac_start(h)==TC_OK);
    assert(tc_mac_read(h,out,1,&p)==TC_OK && p.frames==1 && p.first_frame==0);
    assert(out[0]==.25f);
    unsigned before_release=released;
    fail_observe=TC_DEVICE_LOST;
    /* Driver observation belongs to status/stop, not raw ring reads. */
    assert(tc_mac_status(h)==TC_DEVICE_LOST);
    assert(tc_mac_read(h,out,2,&p)==TC_DEVICE_LOST && p.frames==0);
    assert(released==before_release+1);
    fail_observe=TC_OK;
    assert(tc_mac_abort(h,TC_ABORTED)==TC_DEVICE_LOST);
    assert(tc_mac_close(h,&receipt)==TC_OK && receipt==TC_DEVICE_LOST);
    assert(tc_mac_start(h)==TC_STALE && released==before_release+1);
    h=prepare();assert(tc_mac_start(h)==TC_OK);
    assert(tc_mac_abort(h,TC_PERMISSION_REVOKED)==TC_PERMISSION_REVOKED && opened==released && healthy_stops==1);
    assert(tc_mac_close(h,&receipt)==TC_OK && receipt==TC_PERMISSION_REVOKED);
    h=prepare();assert(tc_mac_start(h)==TC_OK);fail_release=TC_DRIVER_ERROR;
    assert(tc_mac_stop(h)==TC_DRIVER_ERROR && opened==released && healthy_stops==2);
    assert(tc_mac_close(h,&receipt)==TC_DRIVER_ERROR && receipt==TC_DRIVER_ERROR);
    fail_release=TC_OK;
    h=prepare();assert(tc_mac_start(h)==TC_OK);
    assert(tc_mac_close(h,&receipt)==TC_OK && receipt==TC_ABORTED);
    assert(opened==released);
    stop_close_race();
    assert(healthy_stops==3 && healthy_stops+disposals==released);
    puts("PASS actual foreground token owner with fake driver: prepare, late abandoned owner, start/stop, exact drain, release failure, abort/fault, no OS");
    return 0;
}
