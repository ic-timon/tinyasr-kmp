/* Apache-2.0. Internal desktop capture bridge candidate, synthetic-only. */
#ifndef TINYASR_CAPTURE_BRIDGE_H
#define TINYASR_CAPTURE_BRIDGE_H
#include <stdint.h>
#if defined(__GNUC__) || defined(__clang__)
#define TC_API __attribute__((visibility("default")))
#else
#define TC_API
#endif

#ifdef __cplusplus
extern "C" {
#endif

/* Tokens are positive monotonic IDs, not native pointers. Provisional ABI. */
typedef uint64_t tc_handle;
typedef enum tc_result {
    TC_OK=0, TC_EMPTY=1, TC_DRAINED=2, TC_STOPPED=3, TC_ABORTED=4,
    TC_OVERRUN=5, TC_INVALID_PCM=6, TC_DEVICE_LOST=7, TC_INTERRUPTED=8,
    TC_PERMISSION_REVOKED=9, TC_NOT_STARTED=10, TC_STALE=11,
    TC_INVALID_ARGUMENT=12, TC_BAD_STATE=13, TC_UNSUPPORTED=14, TC_LIMIT=15,
    TC_NO_MEMORY=16, TC_PRIVACY_MUTED=17, TC_DRIVER_ERROR=18,
    TC_DEVICE_UNAVAILABLE=19, TC_PERMISSION_DENIED=20, TC_HOST_INACTIVE=21
} tc_result;
enum { TC_ABI=1, TC_MAX_CALLBACK=4096, TC_MAX_RING=262144, TC_MAX_CHANNELS=8 };
typedef struct tc_packet { uint64_t first_frame; uint32_t frames; } tc_packet;

TC_API int32_t tc_version(void);
/* Only a synthetic in-memory session is exported in this slice. No device open. */
TC_API tc_result tc_create_fake(uint32_t rate, uint32_t channels, uint32_t capacity,
                                tc_handle *out);
TC_API tc_result tc_start(tc_handle handle);
/* Test-only injection/control caller. Never called from a native callback;
 * it acquires a bounded registry lease, then calls the same callback core. */
TC_API tc_result tc_fake_push(tc_handle handle, uint64_t first_frame,
                              const float *interleaved, uint32_t sample_count, uint32_t frames);
/* A copied ring cell is not an admitted packet until final worker admission.
 * Output samples are usable only on TC_OK with nonzero packet frames.
 * External status never reports DRAINED while a packet is in flight. */
TC_API tc_result tc_read(tc_handle handle, float *mono, uint32_t capacity, tc_packet *out);
TC_API tc_result tc_status(tc_handle handle);
TC_API tc_result tc_seal(tc_handle handle);
TC_API tc_result tc_abort(tc_handle handle, tc_result reason);
/* Invalidates token admission, then waits for already-admitted short leases;
 * no downstream collector wait. Future backend owner must stop/join and
 * release its lifetime lease BEFORE closing. Separate terminal receipt is
 * sampled atomically at admission closure (DRAINED vs abort/first fault);
 * release return code is independent. Repeated raw close = stale. */
TC_API tc_result tc_close(tc_handle handle, tc_result *terminal);

#ifdef __cplusplus
}
#endif
#endif
