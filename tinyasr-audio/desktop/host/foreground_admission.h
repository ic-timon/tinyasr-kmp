/* Apache-2.0. One-shot host admission shared by AppKit and no-device tests. */
#ifndef TINYASR_FOREGROUND_ADMISSION_H
#define TINYASR_FOREGROUND_ADMISSION_H
#include <stdatomic.h>
#include <stdbool.h>
#include "capture_bridge.h"

typedef struct tc_host_gate {atomic_uint state;} tc_host_gate;
typedef bool (*tc_host_permission)(void *context);
enum { TC_HOST_FG=1,TC_HOST_ARMED=2,TC_HOST_PREPARE=4,TC_HOST_START=8,
       TC_HOST_CANCELLED=16,TC_HOST_FOCUS_LOST=32,
       TC_HOST_CHECKING=64,TC_HOST_READY=128,TC_HOST_DENIED=256 };
static inline void tc_host_init(tc_host_gate *g){atomic_init(&g->state,0);}
static inline bool tc_host_cancelled(tc_host_gate *g){return (atomic_load(&g->state)&TC_HOST_CANCELLED)!=0;}
static inline void tc_host_cancel(tc_host_gate *g){(void)atomic_fetch_or(&g->state,TC_HOST_CANCELLED);}
/* Stop before physical start admission is a cancellation. Once start CAS
 * won, Stop is a normal producer stop/drain request. */
static inline bool tc_host_stop_before_start(tc_host_gate *g){
    unsigned old=atomic_load(&g->state);
    for(;;){
        if(old&TC_HOST_START)return false;
        if(old&TC_HOST_CANCELLED)return true;
        if(atomic_compare_exchange_strong(&g->state,&old,old|TC_HOST_CANCELLED))return true;
    }
}
static inline void tc_host_focus(tc_host_gate *g,bool active){
    unsigned old=atomic_load(&g->state),next;
    do {
        if(active)next=old|TC_HOST_FG;
        else{
            next=old&~TC_HOST_FG;
            if((old&TC_HOST_ARMED) && !(old&TC_HOST_CANCELLED))
                next|=TC_HOST_CANCELLED|TC_HOST_FOCUS_LOST;
        }
    }while(!atomic_compare_exchange_strong(&g->state,&old,next));
}
static inline tc_result tc_host_reason(unsigned state){
    if(state&TC_HOST_CANCELLED)return state&TC_HOST_FOCUS_LOST?TC_HOST_INACTIVE:TC_ABORTED;
    if(!(state&TC_HOST_FG))return TC_HOST_INACTIVE;
    if(!(state&TC_HOST_ARMED))return TC_BAD_STATE;
    return TC_OK;
}
/* Permission dialogue focus changes are not capture admission. Callback
 * may only settle access; a separate foreground click must arm capture. */
static inline bool tc_host_begin_permission(tc_host_gate *g){
    unsigned old=atomic_load(&g->state);
    for(;;){
        if(!(old&TC_HOST_FG) || (old&(TC_HOST_CANCELLED|TC_HOST_CHECKING|TC_HOST_READY|TC_HOST_DENIED|TC_HOST_ARMED)))return false;
        if(atomic_compare_exchange_strong(&g->state,&old,old|TC_HOST_CHECKING))return true;
    }
}
static inline bool tc_host_finish_permission(tc_host_gate *g,bool granted){
    unsigned old=atomic_load(&g->state);
    for(;;){
        if(!(old&TC_HOST_CHECKING) || (old&TC_HOST_CANCELLED))return false;
        unsigned next=(old&~TC_HOST_CHECKING)|(granted?TC_HOST_READY:TC_HOST_DENIED);
        if(atomic_compare_exchange_strong(&g->state,&old,next))return true;
    }
}
static inline bool tc_host_ready(tc_host_gate *g){
    unsigned old=atomic_load(&g->state);
    return (old&TC_HOST_READY) && !(old&(TC_HOST_CANCELLED|TC_HOST_ARMED));
}
static inline bool tc_host_arm(tc_host_gate *g){
    unsigned old=atomic_load(&g->state);
    for(;;){
        if(!(old&TC_HOST_FG) || !(old&TC_HOST_READY) || (old&(TC_HOST_CANCELLED|TC_HOST_ARMED)))return false;
        if(atomic_compare_exchange_strong(&g->state,&old,old|TC_HOST_ARMED))return true;
    }
}
/* A potentially blocking host permission observation is deliberately not
 * admission. Recheck the latch after it returns, then atomically advance
 * the one-shot phase. Cancel/focus loss before CAS prevents native entry;
 * after successful CAS, native work is admitted and may not be interruptible. */
static inline tc_result tc_host_admit(tc_host_gate *g,unsigned phase,tc_host_permission permission,void *context){
    tc_result r=tc_host_reason(atomic_load(&g->state));
    if(r!=TC_OK)return r;
    bool granted=permission(context);
    unsigned old=atomic_load(&g->state);
    for(;;){
        r=tc_host_reason(old);
        if(r!=TC_OK)return r;
        if(!granted)return TC_PERMISSION_REVOKED;
        if((phase==TC_HOST_PREPARE && (old&(TC_HOST_PREPARE|TC_HOST_START))) ||
           (phase==TC_HOST_START && (!(old&TC_HOST_PREPARE) || (old&TC_HOST_START))) ||
           (phase!=TC_HOST_PREPARE && phase!=TC_HOST_START))return TC_BAD_STATE;
        if(atomic_compare_exchange_strong(&g->state,&old,old|phase))return TC_OK;
    }
}
static inline tc_result tc_host_check(tc_host_gate *g,tc_host_permission permission,void *context){
    tc_result r=tc_host_reason(atomic_load(&g->state));
    if(r!=TC_OK)return r;
    bool granted=permission(context);
    r=tc_host_reason(atomic_load(&g->state));
    if(r!=TC_OK)return r;
    return granted?TC_OK:TC_PERMISSION_REVOKED;
}
#endif
