/* Apache-2.0. One exclusive foreground hardware owner, no callback locks. */
#include "mac_driver.h"
#include <pthread.h>
#include <stdbool.h>
#include <stdint.h>
#include <stddef.h>

/* Serialize driver control and short worker reads; never acquired from
 * driver callbacks. Exactly one actual foreground device per process. */
static pthread_mutex_t control=PTHREAD_MUTEX_INITIALIZER;
static tc_handle next=UINT64_C(1)<<62;
static struct {
    tc_handle token, ring;
    tc_session *lease;
    tc_mac_driver *driver;
    tc_result release;
    bool started;
} owner;
static bool matches(tc_handle token){return token && token==owner.token;}
static tc_result release_driver(bool healthy_stop){
    if(owner.driver){
        owner.release=tc_driver_release(owner.driver,healthy_stop);
        owner.driver=NULL;
        if(owner.release!=TC_OK)(void)tc_abort(owner.ring,TC_DRIVER_ERROR);
    }
    if(owner.lease){tc_backend_release(owner.lease);owner.lease=NULL;}
    return owner.release;
}
static void observe(void){
    if(owner.driver && owner.started){
        tc_result r=tc_driver_observe(owner.driver);
        if(r!=TC_OK){(void)tc_abort(owner.ring,r);(void)release_driver(false);}
    }
}
TC_API tc_result tc_mac_prepare(tc_handle *out,tc_mac_format *format){
    if(!out || !format)return TC_INVALID_ARGUMENT;
    *out=0;*format=(tc_mac_format){0,0};
    pthread_mutex_lock(&control);
    tc_result r=TC_LIMIT;
    if(owner.token || next>INT64_MAX)goto done;
    tc_mac_driver *driver=NULL;
    tc_mac_format actual={0,0};
    r=tc_driver_open(&driver,&actual);
    if(r!=TC_OK)goto done;
    tc_handle ring=0;
    /* Bounded ring, roughly 5.46 s at 48 kHz; actual worker starts promptly. */
    r=tc_create_fake(actual.rate,actual.channels,TC_MAX_RING,&ring);
    if(r!=TC_OK){(void)tc_driver_release(driver,false);goto done;}
    tc_session *lease=tc_backend_lease(ring);
    if(!lease){
        tc_result ignored;(void)tc_close(ring,&ignored);
        (void)tc_driver_release(driver,false);r=TC_DRIVER_ERROR;goto done;
    }
    owner.token=next++;owner.ring=ring;owner.lease=lease;owner.driver=driver;
    owner.release=TC_OK;owner.started=false;
    *out=owner.token;*format=actual;
done:
    pthread_mutex_unlock(&control);return r;
}
TC_API tc_result tc_mac_start(tc_handle token){
    pthread_mutex_lock(&control);
    tc_result r=TC_STALE;
    if(matches(token)){
        r=TC_BAD_STATE;
        if(owner.driver && !owner.started && tc_status(owner.ring)==TC_NOT_STARTED){
            r=tc_driver_observe(owner.driver);
            if(r==TC_OK)r=tc_start(owner.ring);
            if(r==TC_OK){
                r=tc_driver_start(owner.driver,owner.lease);
                owner.started=r==TC_OK;
            }
            if(r!=TC_OK){(void)tc_abort(owner.ring,r==TC_PERMISSION_DENIED?TC_PERMISSION_REVOKED:
                    r==TC_DEVICE_LOST?TC_DEVICE_LOST:r==TC_PRIVACY_MUTED?TC_PRIVACY_MUTED:TC_DRIVER_ERROR);
                (void)release_driver(false);}
        }
    }
    pthread_mutex_unlock(&control);return r;
}
TC_API tc_result tc_mac_read(tc_handle token,float *mono,uint32_t capacity,tc_packet *packet){
    if(!packet)return TC_INVALID_ARGUMENT;
    *packet=(tc_packet){0,0};
    pthread_mutex_lock(&control);
    tc_result r=matches(token)?tc_read(owner.ring,mono,capacity,packet):TC_STALE;
    pthread_mutex_unlock(&control);return r;
}
TC_API tc_result tc_mac_status(tc_handle token){
    pthread_mutex_lock(&control);
    tc_result r=TC_STALE;
    if(matches(token)){observe();r=tc_status(owner.ring);}
    pthread_mutex_unlock(&control);return r;
}
TC_API tc_result tc_mac_stop(tc_handle token){
    pthread_mutex_lock(&control);
    tc_result r=TC_STALE;
    if(matches(token)){
        observe();
        r=tc_seal(owner.ring);
        (void)release_driver(owner.started && (r==TC_STOPPED || r==TC_DRAINED));
        r=tc_status(owner.ring);
    }
    pthread_mutex_unlock(&control);return r;
}
TC_API tc_result tc_mac_abort(tc_handle token,tc_result reason){
    pthread_mutex_lock(&control);
    tc_result r=TC_STALE;
    if(matches(token)){
        r=tc_abort(owner.ring,reason);
        if(r!=TC_INVALID_ARGUMENT)(void)release_driver(false);
    }
    pthread_mutex_unlock(&control);return r;
}
TC_API tc_result tc_mac_close(tc_handle token,tc_result *receipt){
    if(!receipt)return TC_INVALID_ARGUMENT;
    *receipt=TC_STALE;
    pthread_mutex_lock(&control);
    tc_result r=TC_STALE;
    if(matches(token)){
        /* Any remaining driver is not a settled normal stop. Disallow
         * DRAINED until actual device release completed. */
        if(owner.driver)(void)tc_abort(owner.ring,TC_ABORTED);
        tc_result released=release_driver(false);
        r=tc_close(owner.ring,receipt);
        if(r==TC_OK && released!=TC_OK)r=released;
        owner.token=0;owner.ring=0;owner.started=false;
    }
    pthread_mutex_unlock(&control);return r;
}
