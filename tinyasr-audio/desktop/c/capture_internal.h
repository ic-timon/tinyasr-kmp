/* Apache-2.0. Not a JNI/cinterop/public header. */
#ifndef TINYASR_CAPTURE_INTERNAL_H
#define TINYASR_CAPTURE_INTERNAL_H
#include "capture_bridge.h"

typedef struct tc_session tc_session;

/* Control-only. Future backend owns a lifetime lease while userdata can
 * refer to the session; release it only after native callbacks quiesce.
 * Actual audio callback must NEVER acquire/release registry leases. */
tc_session *tc_backend_lease(tc_handle handle);
void tc_backend_release(tc_session *session);

/* Actual callback admission/data path, accepts borrowed interleaved f32
 * stable until return. No allocation, mutex, condition, JNI, Kotlin,
 * scheduler calls, external callbacks, I/O or logging. */
tc_result tc_capture_callback(tc_session *session, uint64_t first_frame,
                              const float *interleaved, uint32_t sample_count, uint32_t frames);
uint64_t tc_callback_next_frame(const tc_session *session);
uint32_t tc_callback_channels(const tc_session *session);
uint32_t tc_callback_rate(const tc_session *session);
/* Intentional seal precedes physical stop; stopped notification in Running
 * alone is unexpected. Do not turn an intentional stop into DeviceLost. */
void tc_callback_unexpected_stop(tc_session *session);
tc_result tc_callback_fault(tc_session *session, tc_result reason);
#endif
