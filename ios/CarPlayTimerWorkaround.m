#import <CarPlay/CarPlay.h>
#import <Foundation/Foundation.h>
#import <UIKit/UIKit.h>
#import <objc/message.h>
#import <objc/runtime.h>

/// Keeps React Native's JS timers running while CarPlay is connected and the phone screen is off.
///
/// RCTTiming fires timers shorter than one second from a CADisplayLink on the phone's main screen,
/// and switches to NSTimer only on UIApplicationWillResignActive / DidEnterBackground. A connected
/// CarPlay scene keeps the application active, so RCTTiming stays in display-link mode, but with the
/// phone screen off (or the app's phone scene not on screen) the display link never fires. Every
/// short `setTimeout` — debounces, promise utilities, network timeouts — then stalls until the phone
/// screen comes back on, and the CarPlay browse lists stay empty.
///
/// While a CarPlay scene is connected and no phone scene is in the foreground, this puts every
/// RCTTiming instance into its background (NSTimer) mode, and keeps it there when RCTTiming's own
/// notification observers would switch it back. When a phone scene comes to the foreground, or
/// CarPlay disconnects, the instances return to display-link mode.
///
/// Hooks private RCTTiming methods (`setup`, `appDidMoveToForeground`, `appDidMoveToBackground`).
/// If any is missing in a future React Native, it logs and does nothing.
@interface QueuePlayerCarPlayTimerWorkaround : NSObject
@end

static NSHashTable *sTimings;
static IMP sOriginalSetup;
static IMP sOriginalForeground;
static SEL sForegroundSel;
static SEL sBackgroundSel;
static BOOL sForced;

static BOOL QPShouldForceBackgroundTimers(void)
{
  BOOL carConnected = NO;
  BOOL phoneForeground = NO;
  for (UIScene *scene in UIApplication.sharedApplication.connectedScenes) {
    UISceneSessionRole role = scene.session.role;
    if ([role isEqualToString:CPTemplateApplicationSceneSessionRoleApplication]) {
      carConnected = YES;
    } else if ([role isEqualToString:UIWindowSceneSessionRoleApplication]) {
      UISceneActivationState state = scene.activationState;
      if (state == UISceneActivationStateForegroundActive ||
          state == UISceneActivationStateForegroundInactive) {
        phoneForeground = YES;
      }
    }
  }
  return carConnected && !phoneForeground;
}

static NSArray *QPTimingInstances(void)
{
  @synchronized(sTimings) {
    return sTimings.allObjects;
  }
}

static void QPEnterBackgroundMode(id timing)
{
  ((void (*)(id, SEL))objc_msgSend)(timing, sBackgroundSel);
}

static void QPReevaluate(void)
{
  BOOL forced = QPShouldForceBackgroundTimers();
  if (forced == sForced) {
    return;
  }
  sForced = forced;
  NSLog(@"[RNQP-CarPlay] JS timers %@", forced ? @"forced to background mode" : @"released");
  BOOL appInBackground =
      UIApplication.sharedApplication.applicationState == UIApplicationStateBackground;
  for (id timing in QPTimingInstances()) {
    if (forced) {
      QPEnterBackgroundMode(timing);
    } else if (!appInBackground && ![UIDevice currentDevice].proximityState) {
      ((void (*)(id, SEL))sOriginalForeground)(timing, sForegroundSel);
    }
  }
}

@implementation QueuePlayerCarPlayTimerWorkaround

+ (void)load
{
  Class timingClass = NSClassFromString(@"RCTTiming");
  SEL setupSel = NSSelectorFromString(@"setup");
  SEL foregroundSel = NSSelectorFromString(@"appDidMoveToForeground");
  sForegroundSel = foregroundSel;
  sBackgroundSel = NSSelectorFromString(@"appDidMoveToBackground");
  Method setup = timingClass ? class_getInstanceMethod(timingClass, setupSel) : NULL;
  Method foreground = timingClass ? class_getInstanceMethod(timingClass, foregroundSel) : NULL;
  if (!setup || !foreground || ![timingClass instancesRespondToSelector:sBackgroundSel]) {
    NSLog(@"[RNQP-CarPlay] RCTTiming hooks unavailable; CarPlay timer workaround disabled");
    return;
  }
  sTimings = [NSHashTable weakObjectsHashTable];

  sOriginalSetup = method_setImplementation(setup, imp_implementationWithBlock(^(id timing) {
    ((void (*)(id, SEL))sOriginalSetup)(timing, setupSel);
    @synchronized(sTimings) {
      [sTimings addObject:timing];
    }
    __weak id weakTiming = timing;
    dispatch_async(dispatch_get_main_queue(), ^{
      id strongTiming = weakTiming;
      if (strongTiming && sForced) {
        QPEnterBackgroundMode(strongTiming);
      }
    });
  }));

  // RCTTiming calls this from main-thread notification observers (did become active, will enter
  // foreground, proximity). Activating the CarPlay scene posts them too, with the screen still off.
  sOriginalForeground = method_setImplementation(foreground, imp_implementationWithBlock(^(id timing) {
    if (NSThread.isMainThread) {
      QPReevaluate();
      if (sForced) {
        QPEnterBackgroundMode(timing);
        return;
      }
    }
    ((void (*)(id, SEL))sOriginalForeground)(timing, foregroundSel);
  }));

  for (NSNotificationName name in @[
         UISceneWillConnectNotification,
         UISceneDidDisconnectNotification,
         UISceneWillEnterForegroundNotification,
         UISceneDidActivateNotification,
         UISceneWillDeactivateNotification,
         UISceneDidEnterBackgroundNotification,
       ]) {
    [[NSNotificationCenter defaultCenter] addObserverForName:name
                                                      object:nil
                                                       queue:nil
                                                  usingBlock:^(NSNotification *note) {
      // Scene state settles after the notification is delivered; read it on the next main turn.
      dispatch_async(dispatch_get_main_queue(), ^{
        QPReevaluate();
      });
    }];
  }
}

@end
