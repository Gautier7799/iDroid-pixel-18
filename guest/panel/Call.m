// SPDX-License-Identifier: GPL-3.0-or-later
//
// Injected into SpringBoard (kernel/proc.cpp): shows the phone's call state, which Android owns
// and ikernel keeps (kernel/calls.h, sysctl "net.idroid.call"), as the banner iOS shows. Only the
// state crosses: a number or a contact never reaches this process, so there is nothing to show
// and nothing to keep.
//
// Everything is defensive on purpose. A fault here faults SpringBoard, which is the home screen:
// no swizzling, no touch on another window, every entry point in @try, and the window is made
// once and hidden, never torn down.

#import <UIKit/UIKit.h>
#import <Foundation/Foundation.h>
#include <sys/sysctl.h>

#include "CallPolicy.h"

@interface IdroidCallBanner : NSObject
@end

@implementation IdroidCallBanner {
  UIWindow* _window;
  UILabel* _title;
  int _reported;  // -1: nothing reported yet
  int _shown;     // what the window holds, kIdroidShowNothing when it is hidden
  int _tries;     // window attempts for this state, so a scene that never comes costs nothing
  dispatch_source_t _timer;
}

+ (instancetype)shared {
  static IdroidCallBanner* one;
  static dispatch_once_t once;
  dispatch_once(&once, ^{
    one = [IdroidCallBanner new];
    one->_reported = -1;
    one->_shown = kIdroidShowNothing;
  });
  return one;
}

// u32 state, u32 count (kernel/bsd_sysctl.cpp). -1: the host has not reported one, or the
// channel is down: what is shown stays as it is, and the next tick asks again.
- (int)readState {
  uint32_t value[2] = {0, 0};
  size_t size = sizeof value;
  if (sysctlbyname("net.idroid.call", value, &size, NULL, 0) != 0) return -1;
  if (size < sizeof(uint32_t)) return -1;
  const int state = (int)value[0];
  return (state == kIdroidCallIdle || state == kIdroidCallRinging || state == kIdroidCallOffHook)
             ? state
             : -1;
}

- (UIWindowScene*)scene {
  for (UIScene* scene in UIApplication.sharedApplication.connectedScenes)
    if ([scene isKindOfClass:UIWindowScene.class] &&
        scene.activationState == UISceneActivationStateForegroundActive)
      return (UIWindowScene*)scene;
  return nil;
}

- (BOOL)makeWindowIfNeeded {
  UIWindowScene* scene = [self scene];
  if (scene == nil) return NO;
  if (_window != nil) {
    // One window, ever: a scene that went away (SpringBoard rebuilt its scenes) is put back on
    // the window that exists instead of a second one being made.
    if (_window.windowScene == nil) _window.windowScene = scene;
    return YES;
  }
  _window = [[UIWindow alloc] initWithWindowScene:scene];
  _window.windowLevel = UIWindowLevelAlert + 1;
  _window.backgroundColor = UIColor.clearColor;
  _window.userInteractionEnabled = NO;
  _window.rootViewController = [UIViewController new];

  UIView* card = [UIView new];
  card.translatesAutoresizingMaskIntoConstraints = NO;
  card.backgroundColor = [UIColor colorWithWhite:0.09 alpha:0.97];
  card.layer.cornerRadius = 20;
  card.layer.cornerCurve = kCACornerCurveContinuous;

  UIImageView* glyph = [[UIImageView alloc] initWithImage:[UIImage systemImageNamed:@"phone.fill"]];
  glyph.translatesAutoresizingMaskIntoConstraints = NO;
  glyph.tintColor = UIColor.whiteColor;

  _title = [UILabel new];
  _title.translatesAutoresizingMaskIntoConstraints = NO;
  _title.textColor = UIColor.whiteColor;
  _title.font = [UIFont systemFontOfSize:17 weight:UIFontWeightSemibold];

  [card addSubview:glyph];
  [card addSubview:_title];
  [_window.rootViewController.view addSubview:card];
  [NSLayoutConstraint activateConstraints:@[
    [card.centerXAnchor constraintEqualToAnchor:_window.rootViewController.view.centerXAnchor],
    [card.topAnchor constraintEqualToAnchor:_window.rootViewController.view.topAnchor constant:60],
    [card.widthAnchor constraintEqualToConstant:300],
    [card.heightAnchor constraintEqualToConstant:64],
    [glyph.leadingAnchor constraintEqualToAnchor:card.leadingAnchor constant:20],
    [glyph.centerYAnchor constraintEqualToAnchor:card.centerYAnchor],
    [glyph.widthAnchor constraintEqualToConstant:24],
    [glyph.heightAnchor constraintEqualToConstant:24],
    [_title.leadingAnchor constraintEqualToAnchor:glyph.trailingAnchor constant:14],
    [_title.trailingAnchor constraintEqualToAnchor:card.trailingAnchor constant:-20],
    [_title.centerYAnchor constraintEqualToAnchor:card.centerYAnchor],
  ]];
  _window.hidden = YES;
  return YES;
}

// The state, in the window that exists. Called again on every tick while a call is up, so a
// window that could not be made when the call arrived is made when the scene arrives, and a
// ringing call that becomes off hook changes its title.
- (BOOL)applyShown:(int)shown {
  if (![self makeWindowIfNeeded]) return NO;
  _shown = shown;
  _title.text = shown == kIdroidShowRinging ? @"Incoming Call" : @"Call in Progress";
  if (!_window.hidden) return YES;
  _window.hidden = NO;
  _window.alpha = 0;
  [UIView animateWithDuration:0.25 animations:^{
    self->_window.alpha = 1;
  }];
  return YES;
}

- (void)hide {
  _shown = kIdroidShowNothing;
  _tries = 0;
  if (_window == nil || _window.hidden) return;
  [UIView animateWithDuration:0.25
      animations:^{
        self->_window.alpha = 0;
      }
      completion:^(BOOL done) {
        self->_window.hidden = YES;
        self->_title.text = nil;  // the call's text does not outlive it
      }];
}

- (void)poll {
  @try {
    const int state = [self readState];
    if (state < 0) return;  // the channel is down: what is shown stays, the next tick asks again
    if (state != _reported) {
      _reported = state;
      _tries = 0;
      NSLog(@"idroid-call: %@", state == kIdroidCallRinging ? @"ringing"
                                  : state == kIdroidCallOffHook ? @"off hook"
                                                                : @"idle");
      [self setCadence];
    }
    if (state == kIdroidCallIdle) {
      [self hide];
      return;
    }
    const int shown = idroid_call_show_for(state);
    if (shown == _shown && _window != nil && _window.windowScene != nil && !_window.hidden) return;
    // The state can arrive before SpringBoard has a foreground scene. Each tick asks again until
    // the window is up, and stops asking after kIdroidCallMaxTries for this state.
    if (!idroid_call_may_act(_window != nil && _window.windowScene != nil, _tries)) return;
    if ([self applyShown:shown]) {
      _tries = 0;
    } else if (++_tries == kIdroidCallMaxTries) {
      NSLog(@"idroid-call: no window scene after %d tries; waiting for the next state",
            kIdroidCallMaxTries);
    }
  } @catch (NSException* e) {
    NSLog(@"idroid-call: %@", e.reason);
  }
}

// One timer for the life of the process; only its interval changes: the call's rate while one is
// up, a slower one while nothing is.
- (void)setCadence {
  if (_timer == nil) return;
  const uint64_t ms = idroid_call_poll_ms(_reported);
  dispatch_source_set_timer(_timer, dispatch_time(DISPATCH_TIME_NOW, 0), ms * NSEC_PER_MSEC,
                            100ull * NSEC_PER_MSEC);
}

- (void)start {
  if (_timer != nil) return;
  _timer = dispatch_source_create(DISPATCH_SOURCE_TYPE_TIMER, 0, 0, dispatch_get_main_queue());
  if (_timer == nil) return;
  const uint64_t ms = idroid_call_poll_ms(_reported);
  dispatch_source_set_timer(_timer, dispatch_time(DISPATCH_TIME_NOW, 0), ms * NSEC_PER_MSEC,
                            100ull * NSEC_PER_MSEC);
  __weak IdroidCallBanner* weak = self;
  dispatch_source_set_event_handler(_timer, ^{
    [weak poll];
  });
  dispatch_resume(_timer);
}

@end

// SpringBoard has a main run loop by the time an injected library's initializer runs; the work
// is queued so that nothing of this runs before UIKit is up.
__attribute__((constructor)) static void idroid_call_init(void) {
  @try {
    dispatch_async(dispatch_get_main_queue(), ^{
      [[IdroidCallBanner shared] start];
    });
  } @catch (NSException* e) {
    NSLog(@"idroid-call: %@", e.reason);
  }
}
