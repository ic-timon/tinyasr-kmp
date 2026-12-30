/* Apache-2.0. Static cinterop surface, no OS calls without explicit UI action. */
#ifndef TC_NATIVE_FOREGROUND_HOST_H
#define TC_NATIVE_FOREGROUND_HOST_H
#include <stddef.h>
typedef void (*tc_native_task)(char *message,size_t capacity);
/* Main thread only, user-visible UI; must never run in no-device smoke. */
int tc_native_run_ui(tc_native_task task);
/* CLI-only worker callback attachment probe, no UI/permission/device. */
int tc_native_run_smoke(tc_native_task task);
int tc_native_cached_signal(void);
int tc_native_observe_signal(void);
int tc_native_admit_signal(int phase);
int tc_native_stop_requested(void);
void tc_native_note_phase(int phase);
#endif
