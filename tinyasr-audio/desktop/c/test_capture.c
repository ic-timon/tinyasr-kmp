/* Apache-2.0. Synthetic C harness only; no device APIs. */
#define _POSIX_C_SOURCE 200809L
#include "capture_internal.h"
#include <assert.h>
#include <math.h>
#include <pthread.h>
#include <sched.h>
#include <stdbool.h>
#include <stdatomic.h>
#include <stdio.h>
#include <stdint.h>
#include <string.h>

static tc_result close_handle(tc_handle h) {
    tc_result receipt;
    return tc_close(h,&receipt);
}
static tc_handle opened(uint32_t rate,uint32_t channels,uint32_t capacity) {
    tc_handle h=0;
    assert(tc_create_fake(rate,channels,capacity,&h)==TC_OK && h>0);
    assert(tc_status(h)==TC_NOT_STARTED);
    assert(tc_start(h)==TC_OK);return h;
}
static void simple(void) {
    assert(tc_version()==1);
    tc_handle h=opened(48000,2,4);
    assert(tc_start(h)==TC_BAD_STATE);
    float a[]={1,-1,.5f,.5f,-1,-1};
    assert(tc_fake_push(h,0,a,6,3)==TC_OK);
    float out[4]={9,9,9,9};tc_packet p;
    assert(tc_read(h,out,2,&p)==TC_OK && p.first_frame==0 && p.frames==2);
    assert(out[0]==0 && out[1]==.5f);
    float b[]={1,1,.25f,-.75f,0,0};
    assert(tc_fake_push(h,3,b,6,3)==TC_OK);
    assert(tc_seal(h)==TC_STOPPED);
    assert(tc_fake_push(h,6,b,2,1)==TC_STOPPED);
    assert(tc_read(h,out,4,&p)==TC_OK && p.first_frame==2 && p.frames==4);
    assert(out[0]==-1 && out[1]==1 && out[2]==-.25f && out[3]==0);
    assert(tc_read(h,out,4,&p)==TC_DRAINED && p.first_frame==0 && p.frames==0);
    assert(tc_status(h)==TC_DRAINED);
    tc_result receipt;
    assert(tc_close(h,&receipt)==TC_OK && receipt==TC_DRAINED);
    assert(tc_close(h,&receipt)==TC_STALE && receipt==TC_STALE);
    assert(tc_read(h,out,4,&p)==TC_STALE && p.frames==0);
    assert(tc_start(h)==TC_STALE);
}
static void failures(void) {
    tc_handle h=0;
    assert(tc_create_fake(22050,1,8,&h)==TC_INVALID_ARGUMENT && h==0);
    assert(tc_create_fake(48000,9,8,&h)==TC_INVALID_ARGUMENT && h==0);
    assert(tc_create_fake(48000,1,TC_MAX_RING+1,&h)==TC_INVALID_ARGUMENT && h==0);
    assert(tc_create_fake(16000,1,0,&h)==TC_INVALID_ARGUMENT && h==0);
    float a[]={.1f,.2f,.3f,.4f};
    float out[8];tc_packet p;
    h=opened(16000,1,4);
    assert(tc_fake_push(h,0,a,3,3)==TC_OK);
    assert(tc_fake_push(h,3,a,2,2)==TC_OVERRUN);
    assert(tc_read(h,out,8,&p)==TC_OVERRUN && !p.frames);
    assert(tc_abort(h,TC_ABORTED)==TC_OVERRUN);assert(close_handle(h)==TC_OK);
    const float bad[]={NAN,INFINITY,-INFINITY,1.01f,-1.01f};
    for (size_t i=0;i<sizeof(bad)/sizeof(bad[0]);i++) {
        h=opened(44100,1,8);float input[]={.1f,.2f,bad[i]};
        assert(tc_fake_push(h,0,input,3,3)==TC_INVALID_PCM);
        assert(tc_read(h,out,8,&p)==TC_INVALID_PCM&&!p.frames);
        assert(close_handle(h)==TC_OK);
    }
    h=opened(44100,1,8);
    assert(tc_fake_push(h,1,a,2,2)==TC_INVALID_PCM);assert(close_handle(h)==TC_OK);
    h=opened(44100,1,8);
    assert(tc_fake_push(h,0,a,4,4)==TC_OK);
    assert(tc_fake_push(h,0,a,4,4)==TC_INVALID_PCM);assert(close_handle(h)==TC_OK);
    h=opened(44100,1,8);
    assert(tc_fake_push(h,UINT64_MAX,a,4,4)==TC_INVALID_PCM);assert(close_handle(h)==TC_OK);
    h=opened(44100,2,8);
    assert(tc_fake_push(h,0,a,3,2)==TC_INVALID_PCM);assert(close_handle(h)==TC_OK);
    h=opened(44100,1,8);
    assert(tc_fake_push(h,0,NULL,4,4)==TC_INVALID_PCM);assert(close_handle(h)==TC_OK);
    h=opened(44100,1,8);
    assert(tc_abort(h,TC_DEVICE_LOST)==TC_DEVICE_LOST);
    assert(tc_abort(h,TC_PERMISSION_REVOKED)==TC_DEVICE_LOST);
    assert(tc_fake_push(h,0,a,4,4)==TC_DEVICE_LOST);
    assert(tc_read(h,out,8,&p)==TC_DEVICE_LOST);
    tc_result receipt;assert(tc_close(h,&receipt)==TC_OK && receipt==TC_DEVICE_LOST);
    h=opened(44100,1,8);
    assert(tc_seal(h)==TC_DRAINED);
    tc_session *s=tc_backend_lease(h);assert(s);
    tc_callback_unexpected_stop(s);
    tc_backend_release(s);assert(tc_status(h)==TC_DRAINED);assert(close_handle(h)==TC_OK);
    h=opened(44100,1,8);
    assert(tc_seal(h)==TC_DRAINED);
    assert(tc_abort(h,TC_DEVICE_LOST)==TC_DEVICE_LOST);
    assert(tc_close(h,&receipt)==TC_OK && receipt==TC_DEVICE_LOST);
    h=opened(44100,1,8);
    s=tc_backend_lease(h);assert(s);tc_callback_unexpected_stop(s);
    tc_backend_release(s);assert(tc_status(h)==TC_DEVICE_LOST);assert(close_handle(h)==TC_OK);
}
typedef struct Race {
    tc_handle handle;
    pthread_mutex_t gate;
    pthread_cond_t cond;
    bool admitted,proceed;
    atomic_bool close_done;
    tc_result callback_result,close_result;
} Race;
static void *held_callback(void *arg) {
    Race *r=arg;
    tc_session *s=tc_backend_lease(r->handle);assert(s);
    /* Explicit test barrier OUTSIDE actual callback; models backend lifetime
     * or bounded worker admission, never an operation performed by callback. */
    pthread_mutex_lock(&r->gate);r->admitted=true;pthread_cond_signal(&r->cond);
    while(!r->proceed)pthread_cond_wait(&r->cond,&r->gate);
    pthread_mutex_unlock(&r->gate);
    float a[]={.5f};r->callback_result=tc_capture_callback(s,0,a,1,1);
    tc_backend_release(s);return NULL;
}
static void *closer(void *arg) {
    Race *r=arg;
    r->close_result=close_handle(r->handle);atomic_store(&r->close_done,true);return NULL;
}
static void close_race(void) {
    Race r={.handle=opened(48000,1,8),.gate=PTHREAD_MUTEX_INITIALIZER,
            .cond=PTHREAD_COND_INITIALIZER};
    atomic_init(&r.close_done,false);
    pthread_t producer,close_thread;
    assert(pthread_create(&producer,NULL,held_callback,&r)==0);
    pthread_mutex_lock(&r.gate);
    while(!r.admitted)pthread_cond_wait(&r.cond,&r.gate);
    pthread_mutex_unlock(&r.gate);
    assert(pthread_create(&close_thread,NULL,closer,&r)==0);
    /* Wait until registry rejects new leases; no close can be done while
     * producer retains its actual pointer lease. External timeout in script. */
    while(tc_status(r.handle)!=TC_STALE) sched_yield();
    assert(!atomic_load(&r.close_done));
    assert(close_handle(r.handle)==TC_STALE);
    pthread_mutex_lock(&r.gate);r.proceed=true;pthread_cond_signal(&r.cond);pthread_mutex_unlock(&r.gate);
    assert(pthread_join(producer,NULL)==0 && pthread_join(close_thread,NULL)==0);
    assert(r.callback_result==TC_ABORTED && r.close_result==TC_OK && atomic_load(&r.close_done));
    pthread_mutex_destroy(&r.gate);pthread_cond_destroy(&r.cond);
}
typedef struct Stream {tc_handle h;float samples[12000];float readback[12000];} Stream;
static void *producer(void *arg) {
    Stream *s=arg;
    tc_session *lease=tc_backend_lease(s->h);assert(lease);
    uint64_t at=0;
    while(at<12000) {
        uint32_t n=1+(uint32_t)(at*17%97);
        if(n>12000-at)n=(uint32_t)(12000-at);
        assert(tc_capture_callback(lease,at,s->samples+at,n,n)==TC_OK);at+=n;
    }
    tc_backend_release(lease);
    tc_result r=tc_seal(s->h);assert(r==TC_STOPPED || r==TC_DRAINED);return NULL;
}
static void *reader(void *arg) {
    Stream *s=arg;
    unsigned at=0;
    for(;;) {
        float b[61];tc_packet p;tc_result r=tc_read(s->h,b,61,&p);
        if(r==TC_EMPTY){sched_yield();continue;}
        if(r==TC_DRAINED)break;
        assert(r==TC_OK && p.first_frame==at && at+p.frames<=12000);
        memcpy(s->readback+at,b,p.frames*sizeof(float));at+=p.frames;
    }
    assert(at==12000);return NULL;
}
static void stream(void) {
    Stream s={.h=opened(44100,1,12000)};
    for(int i=0;i<12000;i++)s.samples[i]=(i%127-63)/64.0f;
    pthread_t a,b;assert(pthread_create(&a,NULL,producer,&s)==0);
    assert(pthread_create(&b,NULL,reader,&s)==0);
    assert(pthread_join(a,NULL)==0&&pthread_join(b,NULL)==0);
    assert(memcmp(s.samples,s.readback,sizeof(s.samples))==0);
    assert(close_handle(s.h)==TC_OK);
}

#ifdef TC_TEST_READ_BARRIER
/* Deterministically hold the worker after cursor advancement but before
 * packet admission. Never compiled into native/JNI library objects. */
static pthread_mutex_t read_gate=PTHREAD_MUTEX_INITIALIZER;
static pthread_cond_t read_cond=PTHREAD_COND_INITIALIZER;
static bool hold_read,read_arrived,read_proceed;
void tc_test_before_packet_admission(void) {
    pthread_mutex_lock(&read_gate);
    if(hold_read) {
        read_arrived=true;pthread_cond_signal(&read_cond);
        while(!read_proceed)pthread_cond_wait(&read_cond,&read_gate);
    }
    pthread_mutex_unlock(&read_gate);
}
typedef struct HeldRead {
    tc_handle handle;
    tc_result result,close_result,receipt;
    tc_packet packet;
    float out[2];
} HeldRead;
static void *held_reader(void *arg) {
    HeldRead *r=arg;
    r->result=tc_read(r->handle,r->out,2,&r->packet);
    return NULL;
}
static void *read_closer(void *arg) {
    HeldRead *r=arg;
    r->close_result=tc_close(r->handle,&r->receipt);
    return NULL;
}
static void final_packet_race(bool abort_before_admission) {
    HeldRead r={.handle=opened(16000,1,2)};
    float a[]={.25f,-.5f};
    assert(tc_fake_push(r.handle,0,a,2,2)==TC_OK);
    assert(tc_seal(r.handle)==TC_STOPPED);
    pthread_mutex_lock(&read_gate);
    hold_read=true;read_arrived=false;read_proceed=false;
    pthread_mutex_unlock(&read_gate);
    pthread_t worker,closer;
    assert(pthread_create(&worker,NULL,held_reader,&r)==0);
    pthread_mutex_lock(&read_gate);
    while(!read_arrived)pthread_cond_wait(&read_cond,&read_gate);
    pthread_mutex_unlock(&read_gate);
    /* Ring empty but final packet has not been admitted. */
    assert(tc_status(r.handle)==TC_STOPPED);
    assert(tc_seal(r.handle)==TC_STOPPED);
    if(abort_before_admission) {
        assert(pthread_create(&closer,NULL,read_closer,&r)==0);
        while(tc_status(r.handle)!=TC_STALE)sched_yield();
    }
    pthread_mutex_lock(&read_gate);
    read_proceed=true;hold_read=false;pthread_cond_signal(&read_cond);
    pthread_mutex_unlock(&read_gate);
    assert(pthread_join(worker,NULL)==0);
    if(abort_before_admission) {
        assert(pthread_join(closer,NULL)==0);
        assert(r.result==TC_ABORTED && r.packet.frames==0);
        assert(r.close_result==TC_OK && r.receipt==TC_ABORTED);
    } else {
        assert(r.result==TC_OK && r.packet.first_frame==0 && r.packet.frames==2);
        assert(r.out[0]==a[0] && r.out[1]==a[1]);
        assert(tc_status(r.handle)==TC_DRAINED);
        assert(tc_read(r.handle,r.out,2,&r.packet)==TC_DRAINED && r.packet.frames==0);
        assert(tc_close(r.handle,&r.receipt)==TC_OK && r.receipt==TC_DRAINED);
    }
    assert(tc_status(r.handle)==TC_STALE);
}
#endif

int main(void) {
    simple();failures();stream();close_race();
#ifdef TC_TEST_READ_BARRIER
    final_packet_race(true);final_packet_race(false);
    puts("PASS final packet admission vs external drain/close barrier (both orders)");
#endif
    tc_handle handles[16];
    for(size_t i=0;i<16;i++)handles[i]=opened(16000,1,1);
    tc_handle extra=77;assert(tc_create_fake(16000,1,1,&extra)==TC_LIMIT&&extra==0);
    for(size_t i=0;i<16;i++)assert(close_handle(handles[i])==TC_OK);
    extra=opened(16000,1,1);assert(extra>handles[15]);assert(close_handle(extra)==TC_OK);
    puts("PASS synthetic C capture ABI, callback/order/downmix, faults, bounded slots, close lease/join, actual SPSC threads");
    return 0;
}
