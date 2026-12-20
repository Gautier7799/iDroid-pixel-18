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

static const int kIdle = 0, kRinging = 1, kOffHook = 2;

@interface IdroidCallBanner : NSObject
@end

@implementation IdroidCallBanner {
  UIWindow* _window;
  UILabel* _title;
  int _state;  // -1: nothing reported yet
  dispatch_source_t _timer;
}

+ (instancetype)shared {
  static IdroidCallBanner* one;
  static dispatch_once_t once;
  dispatch_once(&once, ^{
    one = [IdroidCallBanner new];
    one->_state = -1;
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
  return (state == kIdle || state == kRinging || state == kOffHook) ? state : -1;
}

- (UIWindowScene*)scene {
  for (UIScene* scene in UIApplication.sharedApplication.connectedScenes)
    if ([scene isKindOfClass:UIWindowScene.class] &&
        scene.activationState == UISceneActivationStateForegroundActive)
      return (UIWindowScene*)scene;
  return nil;
}

- (void)makeWindowIfNeeded {
  if (_window != nil) return;
  UIWindowScene* scene = [self scene];
  if (scene == nil) return;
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
}

- (void)showState:(int)state {
  [self makeWindowIfNeeded];
  if (_window == nil) return;  // no foreground scene: the next tick tries again
  _title.text = state == kRinging ? @"Incoming Call" : @"Call in Progress";
  if (!_window.hidden) return;
  _window.hidden = NO;
  _window.alpha = 0;
  [UIView animateWithDuration:0.25 animations:^{
    self->_window.alpha = 1;
  }];
}

- (void)hide {
  if (_window == nil || _window.hidden) return;
  [UIView animateWithDuration:0.25
      animations:^{
        self->_window.alpha = 0;
      }
      completion:^(BOOL done) {
        self->_window.hidden = YES;
      }];
}

- (void)poll {
  @try {
    const int state = [self readState];
    if (state < 0 || state == _state) return;
    _state = state;
    NSLog(@"idroid-call: %@", state == kRinging ? @"ringing" : state == kOffHook ? @"off hook" : @"idle");
    if (state == kIdle) [self hide];
    else [self showState:state];
  } @catch (NSException* e) {
    NSLog(@"idroid-call: %@", e.reason);
  }
}

- (void)start {
  if (_timer != nil) return;
  _timer = dispatch_source_create(DISPATCH_SOURCE_TYPE_TIMER, 0, 0, dispatch_get_main_queue());
  if (_timer == nil) return;
  dispatch_source_set_timer(_timer, dispatch_time(DISPATCH_TIME_NOW, 0), 500ull * NSEC_PER_MSEC,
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
