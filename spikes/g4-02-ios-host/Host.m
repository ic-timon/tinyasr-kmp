#import <UIKit/UIKit.h>
#import <Foundation/Foundation.h>
#import <TinyAsrHostProbe/TinyAsrHostProbe.h>

static NSString *Receipt(void) {
    return [NSHomeDirectory() stringByAppendingPathComponent:@"Documents/tinyasr-normal-host-receipt.txt"];
}
static void Record(NSString *value) {
    NSError *error = nil;
    NSString *documents = [NSHomeDirectory() stringByAppendingPathComponent:@"Documents"];
    if (![[NSFileManager defaultManager] createDirectoryAtPath:documents withIntermediateDirectories:YES attributes:nil error:&error]) {
        NSLog(@"TinyASR aggregate stage directory unavailable");
        return;
    }
    if (![value writeToFile:Receipt() atomically:YES encoding:NSUTF8StringEncoding error:&error]) {
        NSLog(@"TinyASR aggregate stage receipt write failed");
    }
}

@interface TinyASRProbeSceneDelegate : UIResponder <UIWindowSceneDelegate>
@property(nonatomic,strong) UIWindow *window;
@end
@implementation TinyASRProbeSceneDelegate
- (void)scene:(UIScene *)scene willConnectToSession:(UISceneSession *)session options:(UISceneConnectionOptions *)options {
    if (![scene isKindOfClass:[UIWindowScene class]]) return;
    self.window = [[UIWindow alloc] initWithWindowScene:(UIWindowScene *)scene];
    self.window.rootViewController = [UIViewController new];
    [self.window makeKeyAndVisible];
}
@end

@interface TinyASRProbeDelegate : UIResponder <UIApplicationDelegate>
@end

@implementation TinyASRProbeDelegate
- (BOOL)application:(UIApplication *)application didFinishLaunchingWithOptions:(NSDictionary *)options {
    // Stage marker confirms normal UIKit delegate admission independently
    // from Kotlin/Native bridge and actual inference.
    Record(@"HOST_STARTED");
    dispatch_async(dispatch_get_global_queue(QOS_CLASS_USER_INITIATED, 0), ^{
        @autoreleasepool {
            Record(@"SDK_ENTERED");
            NSString *root = [NSHomeDirectory() stringByAppendingPathComponent:@"Documents"];
            TAHPSdkProbe *probe = [TAHPSdkProbe new];
            NSString *result = [probe runSdkBundlePath:[NSBundle mainBundle].bundlePath dataRoot:root];
            Record(result);
        }
    });
    return YES;
}
@end

int main(int argc, char *argv[]) {
    @autoreleasepool {
        return UIApplicationMain(argc, argv, nil, NSStringFromClass([TinyASRProbeDelegate class]));
    }
}
