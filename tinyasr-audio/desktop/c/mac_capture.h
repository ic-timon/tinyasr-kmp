/* Apache-2.0. Internal foreground macOS host bridge; never called implicitly. */
#ifndef TINYASR_MAC_CAPTURE_H
#define TINYASR_MAC_CAPTURE_H
#include "capture_bridge.h"

typedef struct tc_mac_format { uint32_t rate, channels; } tc_mac_format;
/* Both prepare and physical start may block or prompt. Host must explicitly
 * authorize the foreground action before either; no OS access in other paths
 * without a valid owner token. Tokens are distinct from synthetic ring IDs. */
TC_API tc_result tc_mac_prepare(tc_handle *out, tc_mac_format *format);
TC_API tc_result tc_mac_start(tc_handle token);
TC_API tc_result tc_mac_read(tc_handle token, float *mono, uint32_t capacity, tc_packet *packet);
TC_API tc_result tc_mac_status(tc_handle token);
TC_API tc_result tc_mac_stop(tc_handle token);
TC_API tc_result tc_mac_abort(tc_handle token, tc_result reason);
TC_API tc_result tc_mac_close(tc_handle token, tc_result *receipt);
#endif
