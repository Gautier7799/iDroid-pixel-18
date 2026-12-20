// SPDX-License-Identifier: GPL-3.0-or-later
#pragma once
#include <stdint.h>

// The banner's decisions, kept apart from UIKit so they are testable on a host: what a reported
// state shows, whether to try the window again, and how often to ask. guest/panel/Call.m makes
// no decision of its own.
enum {
  kIdroidCallIdle = 0,     // kernel/calls.h: what Android reports through net.idroid.call
  kIdroidCallRinging = 1,
  kIdroidCallOffHook = 2,
};

enum {
  kIdroidShowNothing = 0,
  kIdroidShowRinging = 1,
  kIdroidShowOffHook = 2,
};

// A scene that never comes must not cost anything: a call that arrives before SpringBoard has a
// window scene is tried this many times and then left until the next state change.
#define kIdroidCallMaxTries 40

static inline int idroid_call_show_for(int reported) {
  if (reported == kIdroidCallRinging) return kIdroidShowRinging;
  if (reported == kIdroidCallOffHook) return kIdroidShowOffHook;
  return kIdroidShowNothing;
}

// Whether this tick may act. A window that is up always may: the state may have changed, and
// what is shown is then replaced in the window that exists. One that is not is tried at most
// kIdroidCallMaxTries times for a state, so a scene that never comes costs nothing.
static inline int idroid_call_may_act(int window_up, int tries) {
  if (window_up) return 1;
  return tries < kIdroidCallMaxTries;
}

// The poll cadence: the call's own rate while one is up, a slower one while nothing is. Never
// zero, so the channel is always read again.
static inline uint64_t idroid_call_poll_ms(int reported) {
  return reported == kIdroidCallIdle || reported < 0 ? 2000u : 500u;
}
