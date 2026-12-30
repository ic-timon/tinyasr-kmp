/* Apache-2.0. Exact AppKit gate, blocked fake permission, no OS/device APIs. */
#include "foreground_admission.h"
#include <assert.h>
#include <pthread.h>
#include <stdio.h>

typedef struct Probe{
    tc_host_gate gate;
    pthread_mutex_t mutex;
    pthread_cond_t cond;
    bool entered,proceed;
    unsigned phase;
    tc_result outcome;
    unsigned native_calls;
} Probe;
static void grant(tc_host_gate *g){assert(tc_host_begin_permission(g));assert(tc_host_finish_permission(g,true));}
static bool yes(void *arg){(void)arg;return true;}
static bool blocked_permission(void *arg){
    Probe *p=arg;
    pthread_mutex_lock(&p->mutex);p->entered=true;pthread_cond_signal(&p->cond);
    while(!p->proceed)pthread_cond_wait(&p->cond,&p->mutex);
    pthread_mutex_unlock(&p->mutex);return true;
}
static void *attempt(void *arg){
    Probe *p=arg;
    p->outcome=tc_host_admit(&p->gate,p->phase,blocked_permission,p);
    if(p->outcome==TC_OK)p->native_calls++;
    return NULL;
}
static void race(unsigned phase,bool focus){
    Probe p={.mutex=PTHREAD_MUTEX_INITIALIZER,.cond=PTHREAD_COND_INITIALIZER,.phase=phase};
    tc_host_init(&p.gate);tc_host_focus(&p.gate,true);grant(&p.gate);assert(tc_host_arm(&p.gate));
    if(phase==TC_HOST_START)assert(tc_host_admit(&p.gate,TC_HOST_PREPARE,yes,NULL)==TC_OK);
    pthread_t t;assert(pthread_create(&t,NULL,attempt,&p)==0);
    pthread_mutex_lock(&p.mutex);
    while(!p.entered)pthread_cond_wait(&p.cond,&p.mutex);
    pthread_mutex_unlock(&p.mutex);
    if(focus){tc_host_focus(&p.gate,false);tc_host_focus(&p.gate,true);}
    else tc_host_cancel(&p.gate);
    pthread_mutex_lock(&p.mutex);p.proceed=true;pthread_cond_signal(&p.cond);pthread_mutex_unlock(&p.mutex);
    assert(pthread_join(t,NULL)==0);
    assert(p.native_calls==0 && p.outcome==(focus?TC_HOST_INACTIVE:TC_ABORTED));
    assert(tc_host_cancelled(&p.gate));
    pthread_mutex_destroy(&p.mutex);pthread_cond_destroy(&p.cond);
}
int main(void){
    for(unsigned phase=TC_HOST_PREPARE;phase<=TC_HOST_START;phase*=2){
        race(phase,false);race(phase,true);
    }
    tc_host_gate g;tc_host_init(&g);tc_host_focus(&g,true);grant(&g);assert(tc_host_arm(&g));
    assert(tc_host_admit(&g,TC_HOST_START,yes,NULL)==TC_BAD_STATE);
    assert(tc_host_admit(&g,TC_HOST_PREPARE,yes,NULL)==TC_OK);
    assert(tc_host_admit(&g,TC_HOST_PREPARE,yes,NULL)==TC_BAD_STATE);
    tc_host_cancel(&g);
    assert(tc_host_admit(&g,TC_HOST_START,yes,NULL)==TC_ABORTED);
    tc_host_init(&g);tc_host_focus(&g,true);grant(&g);assert(tc_host_arm(&g));
    assert(tc_host_admit(&g,TC_HOST_PREPARE,yes,NULL)==TC_OK);
    assert(tc_host_admit(&g,TC_HOST_START,yes,NULL)==TC_OK);
    tc_host_cancel(&g);
    assert(tc_host_check(&g,yes,NULL)==TC_ABORTED);
    // System permission sheet may deactivate app. No auto-arm or late
    // capture even after grant; actual new click must be foreground.
    tc_host_init(&g);tc_host_focus(&g,true);assert(tc_host_begin_permission(&g));
    tc_host_focus(&g,false);assert(tc_host_finish_permission(&g,true));
    assert(tc_host_ready(&g) && !tc_host_arm(&g));
    assert(!tc_host_finish_permission(&g,false) && tc_host_ready(&g));
    tc_host_focus(&g,true);assert(tc_host_arm(&g));
    assert(!tc_host_finish_permission(&g,true));
    tc_host_focus(&g,false);tc_host_focus(&g,true);
    assert(tc_host_admit(&g,TC_HOST_PREPARE,yes,NULL)==TC_HOST_INACTIVE);
    tc_host_init(&g);tc_host_focus(&g,true);assert(tc_host_begin_permission(&g));
    tc_host_cancel(&g);assert(!tc_host_finish_permission(&g,true));assert(!tc_host_arm(&g));
    tc_host_init(&g);tc_host_focus(&g,true);assert(tc_host_begin_permission(&g));
    assert(tc_host_finish_permission(&g,false));assert(!tc_host_arm(&g));
    assert(!tc_host_finish_permission(&g,true));assert(!tc_host_begin_permission(&g));
    tc_host_init(&g);tc_host_focus(&g,true);grant(&g);assert(tc_host_arm(&g));
    assert(tc_host_admit(&g,TC_HOST_PREPARE,yes,NULL)==TC_OK);
    assert(tc_host_stop_before_start(&g));
    assert(tc_host_admit(&g,TC_HOST_START,yes,NULL)==TC_ABORTED);
    tc_host_init(&g);tc_host_focus(&g,true);grant(&g);assert(tc_host_arm(&g));
    assert(tc_host_admit(&g,TC_HOST_PREPARE,yes,NULL)==TC_OK);
    assert(tc_host_admit(&g,TC_HOST_START,yes,NULL)==TC_OK);
    assert(!tc_host_stop_before_start(&g));assert(!tc_host_cancelled(&g));
    /* First focus loss phase remains frozen even when cleanup finishes
     * and the app becomes active again; no admission relaxation. */
    for(unsigned stage=TC_FOCUS_ARMED;stage<=TC_FOCUS_RELEASE_SETTLED;stage++){
        tc_host_init(&g);tc_host_focus(&g,true);grant(&g);assert(tc_host_arm(&g));
        if(stage>=TC_FOCUS_PREPARE_ADMITTED)assert(tc_host_admit(&g,TC_HOST_PREPARE,yes,NULL)==TC_OK);
        if(stage>=TC_FOCUS_START_ADMITTED)assert(tc_host_admit(&g,TC_HOST_START,yes,NULL)==TC_OK);
        if(stage>=TC_FOCUS_DRIVER_STARTED)tc_host_note_phase(&g,TC_HOST_DRIVER_STARTED);
        if(stage>=TC_FOCUS_DRAIN_REQUESTED)tc_host_note_phase(&g,TC_HOST_DRAIN_REQUESTED);
        if(stage>=TC_FOCUS_RELEASE_ENTERED)tc_host_note_phase(&g,TC_HOST_RELEASE_ENTERED);
        if(stage>=TC_FOCUS_RELEASE_SETTLED)tc_host_note_phase(&g,TC_HOST_RELEASE_SETTLED);
        assert(tc_host_focus_loss_stage(&g)==TC_FOCUS_NONE);
        tc_host_focus(&g,false);tc_host_focus(&g,true);
        tc_host_note_phase(&g,TC_HOST_RELEASE_SETTLED);
        assert(tc_host_focus_loss_stage(&g)==stage);
        assert(tc_host_check(&g,yes,NULL)==TC_HOST_INACTIVE);
    }
    // Concurrent stop/drain marker can be recorded after a higher-ranked
    // release entry. The diagnostic is highest progress, not event order.
    tc_host_init(&g);tc_host_focus(&g,true);grant(&g);assert(tc_host_arm(&g));
    assert(tc_host_admit(&g,TC_HOST_PREPARE,yes,NULL)==TC_OK);
    assert(tc_host_admit(&g,TC_HOST_START,yes,NULL)==TC_OK);
    tc_host_note_phase(&g,TC_HOST_DRIVER_STARTED);
    tc_host_note_phase(&g,TC_HOST_RELEASE_ENTERED);
    tc_host_note_phase(&g,TC_HOST_DRAIN_REQUESTED);
    tc_host_focus(&g,false);tc_host_focus(&g,true);
    tc_host_note_phase(&g,TC_HOST_RELEASE_SETTLED);
    assert(tc_host_focus_loss_stage(&g)==TC_FOCUS_RELEASE_ENTERED);
    assert(tc_host_check(&g,yes,NULL)==TC_HOST_INACTIVE);
    // Modal permission focus change is not a capture foreground fault.
    tc_host_init(&g);tc_host_focus(&g,true);assert(tc_host_begin_permission(&g));
    tc_host_focus(&g,false);assert(tc_host_finish_permission(&g,true));tc_host_focus(&g,true);
    assert(tc_host_focus_loss_stage(&g)==TC_FOCUS_NONE);assert(tc_host_arm(&g));
    tc_host_cancel(&g);tc_host_focus(&g,false);assert(tc_host_focus_loss_stage(&g)==TC_FOCUS_NONE);
    puts("PASS diagnostic focus loss milestone sticky, modal/cancel excluded");
    puts("PASS explicit permission then separate foreground start; no auto capture, cancel/deny sticky");
    puts("PASS exact host admission: blocked permission cancel/focus before prepare/start, no late native call");
    return 0;
}
