/* Apache-2.0. Synthetic desktop capture ownership and SPSC callback. */
#define _POSIX_C_SOURCE 200809L
#include "capture_internal.h"
#include <pthread.h>
#include <stdatomic.h>
#include <stdbool.h>
#include <stdint.h>
#include <stddef.h>
#include <stdlib.h>
#include <math.h>
#include <limits.h>

enum { TC_MAX_SESSIONS=16 };
struct tc_session {
    tc_handle token;
    uint32_t channels, capacity, rate;
    float *cells;
    _Atomic uint64_t write, read;
    _Atomic int state;
    _Atomic bool producing, consuming;
    /* registry mutex only; NEVER accessed by callback */
    size_t active;
    bool closing;
};

static pthread_mutex_t registry=PTHREAD_MUTEX_INITIALIZER;
static pthread_cond_t settled=PTHREAD_COND_INITIALIZER;
static tc_session *slots[TC_MAX_SESSIONS];
static uint64_t next_token=1;

static tc_session *find(tc_handle token) {
    if (!token) return NULL;
    for (size_t i=0;i<TC_MAX_SESSIONS;i++)
        if (slots[i] && slots[i]->token==token) return slots[i];
    return NULL;
}
tc_session *tc_backend_lease(tc_handle token) {
    pthread_mutex_lock(&registry);
    tc_session *s=find(token);
    if (!s || s->closing || s->active==SIZE_MAX) s=NULL;
    else s->active++;
    pthread_mutex_unlock(&registry);
    return s;
}
void tc_backend_release(tc_session *s) {
    pthread_mutex_lock(&registry);
    if (--s->active==0) pthread_cond_broadcast(&settled);
    pthread_mutex_unlock(&registry);
}

static bool valid_fault(tc_result reason) {
    return reason==TC_ABORTED || reason==TC_OVERRUN || reason==TC_INVALID_PCM ||
           reason==TC_DEVICE_LOST || reason==TC_INTERRUPTED || reason==TC_PERMISSION_REVOKED ||
           reason==TC_PRIVACY_MUTED || reason==TC_DRIVER_ERROR || reason==TC_HOST_INACTIVE;
}
static bool live(int state) {
    return state==TC_OK || state==TC_STOPPED || state==TC_NOT_STARTED;
}
/* Atomic terminal reason: first terminal transition wins. */
tc_result tc_callback_fault(tc_session *s, tc_result reason) {
    if (!s || !valid_fault(reason)) return TC_INVALID_ARGUMENT;
    int previous=atomic_load(&s->state);
    while (live(previous)) {
        if (atomic_compare_exchange_strong(&s->state,&previous,reason)) return reason;
    }
    return (tc_result)previous;
}
uint64_t tc_callback_next_frame(const tc_session *s) { return atomic_load(&s->write); }
uint32_t tc_callback_channels(const tc_session *s) { return s->channels; }
uint32_t tc_callback_rate(const tc_session *s) { return s->rate; }
void tc_callback_unexpected_stop(tc_session *s) {
    int running=TC_OK;
    (void)atomic_compare_exchange_strong(&s->state,&running,TC_DEVICE_LOST);
}

int32_t tc_version(void) { return TC_ABI; }

tc_result tc_create_fake(uint32_t rate,uint32_t channels,uint32_t capacity,tc_handle *out) {
    if (!out) return TC_INVALID_ARGUMENT;
    *out=0;
    if (!(rate==16000 || rate==44100 || rate==48000) || !channels ||
        channels>TC_MAX_CHANNELS || !capacity || capacity>TC_MAX_RING) return TC_INVALID_ARGUMENT;
    tc_session *s=calloc(1,sizeof(*s));
    if (!s) return TC_NO_MEMORY;
    s->cells=calloc(capacity,sizeof(float));
    if (!s->cells) {free(s);return TC_NO_MEMORY;}
    s->rate=rate;s->channels=channels;s->capacity=capacity;
    atomic_init(&s->write,0);atomic_init(&s->read,0);
    atomic_init(&s->state,TC_NOT_STARTED);
    atomic_init(&s->producing,false);atomic_init(&s->consuming,false);
    /* Reject platforms where callback atomics could hide an internal lock. */
    if (!atomic_is_lock_free(&s->write) || !atomic_is_lock_free(&s->read) ||
        !atomic_is_lock_free(&s->state) || !atomic_is_lock_free(&s->producing) ||
        !atomic_is_lock_free(&s->consuming)) {
        free(s->cells);free(s);return TC_UNSUPPORTED;
    }
    pthread_mutex_lock(&registry);
    size_t i=0;while (i<TC_MAX_SESSIONS && slots[i]) i++;
    if (i==TC_MAX_SESSIONS || next_token>INT64_MAX) {
        pthread_mutex_unlock(&registry);free(s->cells);free(s);return TC_LIMIT;
    }
    s->token=next_token++;
    slots[i]=s;
    *out=s->token;
    pthread_mutex_unlock(&registry);
    return TC_OK;
}
tc_result tc_start(tc_handle token) {
    tc_session *s=tc_backend_lease(token);
    if (!s) return TC_STALE;
    int ready=TC_NOT_STARTED;
    bool success=atomic_compare_exchange_strong(&s->state,&ready,TC_OK);
    tc_backend_release(s);
    return success?TC_OK:TC_BAD_STATE;
}

/* Bounded callback core, called directly by actual native userdata (future)
 * and by injected fake backend under its lifetime lease. Mono downmix uses
 * the same Double/mean policy as G8-02; unpublished partial cell writes
 * are never exposed when validation fails. */
tc_result tc_capture_callback(tc_session *s,uint64_t first_frame,const float *input,
                              uint32_t sample_count,uint32_t frames) {
    if (!s) return TC_INVALID_ARGUMENT;
    int admitted=atomic_load(&s->state);
    if (admitted!=TC_OK) return (tc_result)admitted;
    bool idle=false;
    if (!atomic_compare_exchange_strong(&s->producing,&idle,true)) {
        return atomic_load(&s->state)==TC_OK?
            tc_callback_fault(s,TC_INVALID_PCM):(tc_result)atomic_load(&s->state);
    }
    tc_result result;
    admitted=atomic_load(&s->state);
    if (admitted!=TC_OK) {result=(tc_result)admitted;goto finish;}
    uint64_t start=atomic_load(&s->write);
    if (!input || !frames || frames>TC_MAX_CALLBACK || sample_count!=frames*s->channels ||
        first_frame!=start || start>INT64_MAX-(uint64_t)frames) {
        result=tc_callback_fault(s,TC_INVALID_PCM);goto finish;
    }
    uint64_t used=start-atomic_load(&s->read);
    if (used>s->capacity || frames>s->capacity-used) {
        result=tc_callback_fault(s,TC_OVERRUN);goto finish;
    }
    unsigned index=(unsigned)(start%s->capacity);
    unsigned at=0;
    for (uint32_t i=0;i<frames;i++) {
        double sum=0.0;
        for (uint32_t ch=0;ch<s->channels;ch++) {
            float sample=input[at++];
            if (!isfinite(sample) || sample<-1.0f || sample>1.0f) {
                result=tc_callback_fault(s,TC_INVALID_PCM);goto finish;
            }
            sum+=(double)sample;
        }
        s->cells[index]=(float)(sum/s->channels);
        if (++index==s->capacity) index=0;
    }
    admitted=atomic_load(&s->state);
    if (admitted!=TC_OK && admitted!=TC_STOPPED) {
        result=(tc_result)admitted;goto finish;
    }
    atomic_store(&s->write,start+frames);
    result=TC_OK;
finish:
    atomic_store(&s->producing,false);
    return result;
}
tc_result tc_fake_push(tc_handle token,uint64_t first_frame,const float *input,
                      uint32_t sample_count,uint32_t frames) {
    tc_session *s=tc_backend_lease(token);
    if (!s) return TC_STALE;
    tc_result r=tc_capture_callback(s,first_frame,input,sample_count,frames);
    tc_backend_release(s);
    return r;
}
/* External drain observation includes packet admission, not just ring occupancy.
 * Only the current reader may ignore its own consuming flag. */
static tc_result status_of(tc_session *s,bool own_reader) {
    int state=atomic_load(&s->state);
    if (state==TC_STOPPED && !atomic_load(&s->producing) &&
        atomic_load(&s->read)==atomic_load(&s->write) &&
        (own_reader || !atomic_load(&s->consuming))) {
        state=atomic_load(&s->state);
        if(state==TC_STOPPED)return TC_DRAINED;
    }
    return (tc_result)state;
}
tc_result tc_status(tc_handle token) {
    tc_session *s=tc_backend_lease(token);
    if (!s) return TC_STALE;
    tc_result r=status_of(s,false);
    tc_backend_release(s);return r;
}
tc_result tc_read(tc_handle token,float *output,uint32_t capacity,tc_packet *out) {
    if (!out) return TC_INVALID_ARGUMENT;
    out->first_frame=0;out->frames=0;
    if (!output || !capacity || capacity>TC_MAX_CALLBACK) return TC_INVALID_ARGUMENT;
    tc_session *s=tc_backend_lease(token);
    if (!s) return TC_STALE;
    bool idle=false;
    if (!atomic_compare_exchange_strong(&s->consuming,&idle,true)) {
        tc_result r=tc_callback_fault(s,TC_INVALID_PCM);
        tc_backend_release(s);return r;
    }
    tc_result r=status_of(s,true);
    if (r!=TC_OK && r!=TC_STOPPED) goto done;
    uint64_t start=atomic_load(&s->read);
    uint64_t available=atomic_load(&s->write)-start;
    if (available>s->capacity) {r=tc_callback_fault(s,TC_INVALID_PCM);goto done;}
    uint32_t n=(uint32_t)(available<capacity?available:capacity);
    if (!n) {r=status_of(s,true);if(r==TC_OK || r==TC_STOPPED)r=TC_EMPTY;goto done;}
    unsigned index=(unsigned)(start%s->capacity);
    for(uint32_t i=0;i<n;i++) {
        output[i]=s->cells[index];
        if(++index==s->capacity)index=0;
    }
    atomic_store(&s->read,start+n);
#ifdef TC_TEST_READ_BARRIER
    /* Only linked into synthetic executable tests, never bridge artifacts. */
    extern void tc_test_before_packet_admission(void);
    tc_test_before_packet_admission();
#endif
    /* Worker-only admission gate, shared with close. Callback never locks.
     * Cursor advancement allows the producer to reuse copied cells but does
     * not by itself admit packet metadata or a successful EOF. */
    pthread_mutex_lock(&registry);
    r=(tc_result)atomic_load(&s->state);
    if (r==TC_OK || r==TC_STOPPED) {
        out->first_frame=start;out->frames=n;r=TC_OK;
    }
    atomic_store(&s->consuming,false);
    pthread_mutex_unlock(&registry);
    tc_backend_release(s);
    return r;
done:
    pthread_mutex_lock(&registry);
    int state=atomic_load(&s->state);
    if (!live(state))r=(tc_result)state;
    atomic_store(&s->consuming,false);
    pthread_mutex_unlock(&registry);
    tc_backend_release(s);
    return r;
}
tc_result tc_seal(tc_handle token) {
    tc_session *s=tc_backend_lease(token);
    if (!s) return TC_STALE;
    int previous=atomic_load(&s->state);
    while (previous==TC_OK || previous==TC_NOT_STARTED) {
        if (atomic_compare_exchange_strong(&s->state,&previous,TC_STOPPED)) break;
    }
    tc_result r=status_of(s,false);
    tc_backend_release(s);return r;
}
tc_result tc_abort(tc_handle token,tc_result reason) {
    if (!valid_fault(reason)) return TC_INVALID_ARGUMENT;
    tc_session *s=tc_backend_lease(token);
    if (!s) return TC_STALE;
    tc_result r=tc_callback_fault(s,reason);
    tc_backend_release(s);return r;
}
tc_result tc_close(tc_handle token,tc_result *terminal) {
    if (!terminal) return TC_INVALID_ARGUMENT;
    *terminal=TC_STALE;
    pthread_mutex_lock(&registry);
    tc_session *s=find(token);
    if (!s || s->closing) {pthread_mutex_unlock(&registry);return TC_STALE;}
    s->closing=true;
    /* Close must not lose a fault arriving after worker EOF but before
     * release. Atomically seal the reason and return it separately from
     * resource release. No faults can be newly recorded after abort wins. */
    int previous=atomic_load(&s->state);
    while (live(previous)) {
        bool drained=previous==TC_STOPPED && !atomic_load(&s->producing) &&
                     atomic_load(&s->read)==atomic_load(&s->write) &&
                     !atomic_load(&s->consuming);
        if (atomic_compare_exchange_strong(&s->state,&previous,TC_ABORTED)) {
            *terminal=drained?TC_DRAINED:TC_ABORTED;
            break;
        }
    }
    if (!live(previous)) *terminal=(tc_result)previous;
    /* Only control thread waits. Already admitted bounded fake operations
     * release independently of downstream. Real device lease must have
     * been stopped/joined first; no hardware owner in this candidate. */
    while(s->active>0) pthread_cond_wait(&settled,&registry);
    for(size_t i=0;i<TC_MAX_SESSIONS;i++) if(slots[i]==s) {slots[i]=NULL;break;}
    pthread_mutex_unlock(&registry);
    /* Clear owned volatile PCM after all leases settle, never in callback. */
    for(volatile float *cell=s->cells;cell<s->cells+s->capacity;cell++)*cell=0.0f;
    free(s->cells);free(s);return TC_OK;
}
