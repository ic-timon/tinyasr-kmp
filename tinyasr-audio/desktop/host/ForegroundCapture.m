/* Apache-2.0. Dedicated one-shot foreground test app. No automatic capture. */
#import <AppKit/AppKit.h>
#import <AVFoundation/AVFoundation.h>
#include <stdatomic.h>
#include <math.h>
#include <time.h>
#include <unistd.h>
#include "mac_capture.h"
#include "foreground_admission.h"

static bool granted_now(void *context){
    (void)context;
    return [AVCaptureDevice authorizationStatusForMediaType:AVMediaTypeAudio]==AVAuthorizationStatusAuthorized;
}

static double monotonic(void){
    struct timespec t;clock_gettime(CLOCK_MONOTONIC,&t);
    return (double)t.tv_sec+(double)t.tv_nsec/1e9;
}
@interface CaptureApp : NSObject<NSApplicationDelegate,NSWindowDelegate>
@end
@implementation CaptureApp {
    NSWindow *window;
    NSTextField *status;
    NSButton *startButton,*stopButton,*cancelButton;
    tc_host_gate admission;
    atomic_bool stopRequested;
    BOOL running,terminating;
}
- (void)applicationDidFinishLaunching:(NSNotification *)notice {
    (void)notice;
    tc_host_init(&admission);atomic_init(&stopRequested,false);
    window=[[NSWindow alloc] initWithContentRect:NSMakeRect(0,0,550,260)
        styleMask:NSWindowStyleMaskTitled|NSWindowStyleMaskClosable
        backing:NSBackingStoreBuffered defer:NO];
    window.title=@"TinyASR: foreground microphone validation (optional)";
    window.delegate=self;
    NSStackView *stack=[[NSStackView alloc] initWithFrame:NSMakeRect(20,20,510,220)];
    stack.orientation=NSUserInterfaceLayoutOrientationVertical;stack.alignment=NSLayoutAttributeLeading;
    stack.spacing=14;
    NSTextField *explanation=[NSTextField wrappingLabelWithString:
        @"Only Start requests microphone access. Maximum capture target: 5 seconds after start. No saved audio, transcription, upload or playback. Results are aggregate native frame count and RMS. You may Stop (drain) or Cancel (discard) at any time."];
    explanation.preferredMaxLayoutWidth=500;[stack addArrangedSubview:explanation];
    status=[NSTextField wrappingLabelWithString:@"Idle. No microphone action has occurred."];
    status.preferredMaxLayoutWidth=500;[stack addArrangedSubview:status];
    NSStackView *buttons=[NSStackView stackViewWithViews:@[]];
    startButton=[NSButton buttonWithTitle:@"Start 5-second test" target:self action:@selector(begin:)];
    stopButton=[NSButton buttonWithTitle:@"Stop and drain" target:self action:@selector(stop:)];
    cancelButton=[NSButton buttonWithTitle:@"Cancel and discard" target:self action:@selector(cancel:)];
    stopButton.enabled=NO;cancelButton.enabled=NO;
    [buttons addArrangedSubview:startButton];[buttons addArrangedSubview:stopButton];
    [buttons addArrangedSubview:cancelButton];[stack addArrangedSubview:buttons];
    [window.contentView addSubview:stack];[window center];[window makeKeyAndOrderFront:nil];
    [NSApp activate];tc_host_focus(&admission,NSApp.isActive);
}
- (void)applicationDidBecomeActive:(NSNotification *)notice {
    (void)notice;tc_host_focus(&admission,true);
}
- (void)applicationDidResignActive:(NSNotification *)notice {
    (void)notice;tc_host_focus(&admission,false);
    /* Permission sheet itself may temporarily steal focus. Capture worker
     * always rechecks active status before opening and during capture. */
}
- (BOOL)windowShouldClose:(NSWindow *)sender {
    (void)sender;[NSApp terminate:nil];return NO;
}
- (NSApplicationTerminateReply)applicationShouldTerminate:(NSApplication *)sender {
    (void)sender;
    if(running){terminating=YES;tc_host_cancel(&admission);
        status.stringValue=@"Cancelling; waiting for physical release…";return NSTerminateLater;}
    return NSTerminateNow;
}
- (void)stop:(id)sender {
    (void)sender;atomic_store(&stopRequested,true);stopButton.enabled=NO;
    status.stringValue=@"Stopping and draining (no raw audio retained)…";
}
- (void)cancel:(id)sender {
    (void)sender;tc_host_cancel(&admission);
    stopButton.enabled=NO;cancelButton.enabled=NO;
    status.stringValue=@"Cancelling; waiting for physical release…";
}
- (void)finish:(NSString *)message {
    running=NO;stopButton.enabled=NO;cancelButton.enabled=NO;status.stringValue=message;
    /* One attempt per launch; no re-request or automatic retry. */
    if(terminating)[NSApp replyToApplicationShouldTerminate:YES];
}
- (void)begin:(id)sender {
    (void)sender;
    if(running || !startButton.enabled || !NSApp.isActive)return;
    startButton.enabled=NO;cancelButton.enabled=YES;running=YES;
    status.stringValue=@"Checking microphone permission for this explicit attempt…";
    AVAuthorizationStatus permission=[AVCaptureDevice authorizationStatusForMediaType:AVMediaTypeAudio];
    if(permission==AVAuthorizationStatusNotDetermined){
        [AVCaptureDevice requestAccessForMediaType:AVMediaTypeAudio completionHandler:^(BOOL granted){
            dispatch_async(dispatch_get_main_queue(),^{[self authorized:granted];});
        }];
    } else if(permission==AVAuthorizationStatusAuthorized)[self authorized:YES];
    else [self finish:permission==AVAuthorizationStatusRestricted?
        @"Restricted. No capture attempted.":@"Denied. No capture attempted."];
}
- (void)authorized:(BOOL)granted {
    if(!granted || !NSApp.isActive || !tc_host_arm(&admission)){
        [self finish:granted?@"Cancelled/inactive. No capture attempted.":@"Permission denied. No capture attempted."];return;
    }
    status.stringValue=@"Preparing the selected native input; Cancel prevents a late start.";
    dispatch_async(dispatch_get_global_queue(QOS_CLASS_USER_INITIATED,0),^{[self acquire];});
}
- (void)acquire {
    tc_handle h=0;tc_mac_format format={0,0};
    tc_result r=TC_ABORTED,receipt=TC_STALE,release=TC_STALE;
    uint64_t count=0;double sum=0;BOOL normal=NO;
    float buffer[1024];tc_packet packet;
    r=tc_host_admit(&admission,TC_HOST_PREPARE,granted_now,NULL);
    if(r==TC_OK)r=tc_mac_prepare(&h,&format);
    if(r==TC_OK){
        r=tc_host_admit(&admission,TC_HOST_START,granted_now,NULL);
        if(r==TC_OK)r=tc_mac_start(h);
    }
    if(r==TC_OK){
        double until=monotonic()+5.0;
        dispatch_async(dispatch_get_main_queue(),^{
            if(!tc_host_cancelled(&admission)){stopButton.enabled=YES;status.stringValue=@"Capturing (up to 5 seconds)…";}
        });
        for(;;){
            tc_result allowed=tc_host_check(&admission,granted_now,NULL);
            if(allowed!=TC_OK){r=tc_mac_abort(h,allowed);break;}
            if(atomic_load(&stopRequested)||monotonic()>=until){
                r=tc_mac_stop(h);
                if(r!=TC_STOPPED && r!=TC_DRAINED)break;
                for(;;){
                    allowed=tc_host_check(&admission,granted_now,NULL);
                    if(allowed!=TC_OK){r=tc_mac_abort(h,allowed);break;}
                    r=tc_mac_read(h,buffer,1024,&packet);
                    if(r==TC_DRAINED){normal=YES;break;}
                    if(r!=TC_OK)break;
                    if(!packet.frames || packet.first_frame!=count){r=TC_INVALID_PCM;break;}
                    for(unsigned i=0;i<packet.frames;i++)sum+=(double)buffer[i]*buffer[i];
                    count+=packet.frames;
                }
                break;
            }
            r=tc_mac_status(h);
            if(r!=TC_OK)break;
            r=tc_mac_read(h,buffer,1024,&packet);
            if(r==TC_EMPTY){usleep(2000);continue;}
            if(r!=TC_OK)break;
            if(!packet.frames || packet.first_frame!=count){r=TC_INVALID_PCM;break;}
            for(unsigned i=0;i<packet.frames;i++)sum+=(double)buffer[i]*buffer[i];
            count+=packet.frames;
        }
    }
    if(h){
        if(normal){
            tc_result allowed=tc_host_check(&admission,granted_now,NULL);
            if(allowed!=TC_OK){r=tc_mac_abort(h,allowed);normal=NO;}
        }
        if(!normal){
            tc_result reason=r==TC_PERMISSION_REVOKED||r==TC_HOST_INACTIVE?r:TC_ABORTED;
            (void)tc_mac_abort(h,reason);
        }
        release=tc_mac_close(h,&receipt);
    }
    /* Never persist/log raw samples or aborted aggregate; clear worker scratch. */
    for(volatile float *p=buffer;p<buffer+1024;p++)*p=0.0f;
    NSString *message;
    if(normal && count && release==TC_OK && receipt==TC_DRAINED &&
       !tc_host_cancelled(&admission)){
        message=[NSString stringWithFormat:@"Released. %llu native mono frames, %u Hz / %u source channels, RMS %.6f. No raw data stored.",
            (unsigned long long)count,format.rate,format.channels,sqrt(sum/count)];
    }else{
        message=[NSString stringWithFormat:@"No successful capture. Result %d, terminal %d, release %d. No aggregate retained.",
            r,receipt,release];
    }
    dispatch_async(dispatch_get_main_queue(),^{[self finish:tc_host_cancelled(&admission)?
        [NSString stringWithFormat:@"Cancelled. Aggregate discarded. Terminal %d, release %d.",receipt,release]:message];});
}
@end
int main(void){
    @autoreleasepool {
        NSApplication *app=NSApplication.sharedApplication;
        app.activationPolicy=NSApplicationActivationPolicyRegular;
        CaptureApp *delegate=[CaptureApp new];app.delegate=delegate;
        [app run];
    }
    return 0;
}
