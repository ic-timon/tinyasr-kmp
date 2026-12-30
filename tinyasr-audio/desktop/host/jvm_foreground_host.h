/* Apache-2.0. Local AppKit host embedding verified JVM task. */
#ifndef TC_JVM_FOREGROUND_HOST_H
#define TC_JVM_FOREGROUND_HOST_H
#import <Foundation/Foundation.h>
#include "foreground_admission.h"
NSString * tc_jvm_preflight(void);
NSString *tc_jvm_foreground_run(tc_host_gate *gate,atomic_bool *stop,tc_host_permission permission);
#endif
