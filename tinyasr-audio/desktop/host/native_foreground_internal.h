/* Apache-2.0. Private AppKit worker adapter. */
#ifndef TC_NATIVE_FOREGROUND_INTERNAL_H
#define TC_NATIVE_FOREGROUND_INTERNAL_H
#import <Foundation/Foundation.h>
#include "foreground_admission.h"
#include "native_foreground_host.h"
NSString *tc_native_foreground_run(tc_host_gate *gate,atomic_bool *stop,tc_host_permission permission);
int tc_native_ui_main(void);
#endif
