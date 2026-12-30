/* Apache-2.0. Private control-only driver seam. */
#ifndef TINYASR_MAC_DRIVER_H
#define TINYASR_MAC_DRIVER_H
#include "capture_internal.h"
#include "mac_capture.h"
#include <stdbool.h>
typedef struct tc_mac_driver tc_mac_driver;
/* A successful open returns an owned non-running driver. No callbacks may
 * dereference session until start; close synchronously quiesces callbacks. */
tc_result tc_driver_open(tc_mac_driver **out,tc_mac_format *format);
tc_result tc_driver_start(tc_mac_driver *driver,tc_session *session);
tc_result tc_driver_observe(tc_mac_driver *driver);
/* healthy_stop is only requested for explicit normal stop; faults, abort,
 * abandonment and uncertain start use direct disposal. */
tc_result tc_driver_release(tc_mac_driver *driver,bool healthy_stop);
#endif
