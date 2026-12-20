// SPDX-License-Identifier: GPL-3.0-or-later

// guest/panel/CallPolicy.h: the banner's decisions, walked through the order a call takes them
// in - a call that arrives before SpringBoard has a window scene, the scene arriving later, the
// call moving from ringing to off hook, and the call ending.
#include <cstdio>

#include "../../guest/panel/CallPolicy.h"

static int failures = 0;

static void check(bool cond, const char* msg) {
  printf("%s: %s\n", msg, cond ? "ok" : "FAILED");
  if (!cond) ++failures;
}

// What Call.m keeps: the reported state, what the window shows, the tries for this state, and
// whether a window with a live scene is up.
struct Banner {
  int reported = -1;
  int shown = kIdroidShowNothing;
  int tries = 0;
  bool window_up = false;

  // One tick of -poll with `state` read from the channel, and `scene_ready` telling whether
  // SpringBoard has a foreground scene this time.
  void tick(int state, bool scene_ready) {
    if (state != reported) {
      reported = state;
      tries = 0;
    }
    if (state == kIdroidCallIdle) {
      shown = kIdroidShowNothing;
      tries = 0;
      window_up = false;
      return;
    }
    const int want = idroid_call_show_for(state);
    if (want == shown && window_up) return;
    if (!idroid_call_may_act(window_up, tries)) return;
    if (scene_ready) {
      window_up = true;
      shown = want;
      tries = 0;
    } else {
      ++tries;
    }
  }
};

int main() {
  Banner b;

  // The call arrives before the scene: nothing shows, and the banner keeps asking.
  b.tick(kIdroidCallRinging, false);
  check(b.shown == kIdroidShowNothing && !b.window_up, "ringing before the scene shows nothing");
  check(b.tries == 1, "and counts the try");

  // The scene arrives: the banner appears, without a second window.
  b.tick(kIdroidCallRinging, true);
  check(b.shown == kIdroidShowRinging && b.window_up, "the scene arriving shows the call");
  check(b.tries == 0, "a window that is up clears the tries");

  // The call is answered: the same window, the other title.
  b.tick(kIdroidCallOffHook, true);
  check(b.shown == kIdroidShowOffHook, "off hook replaces ringing in the same window");

  // The call ends: nothing shown, nothing tried.
  b.tick(kIdroidCallIdle, true);
  check(b.shown == kIdroidShowNothing && !b.window_up, "idle hides it");
  check(idroid_call_may_act(true, kIdroidCallMaxTries) == 1,
        "a window that is up may always be told the state");

  // A scene that never comes costs a bounded number of tries, then nothing.
  Banner never;
  for (int i = 0; i < 1000; ++i) never.tick(kIdroidCallRinging, false);
  check(never.tries == kIdroidCallMaxTries, "tries stop at the cap");
  check(!never.window_up, "and nothing was shown");

  // The cadence: slower while nothing is up, and never zero.
  check(idroid_call_poll_ms(kIdroidCallIdle) == 2000, "idle polls slowly");
  check(idroid_call_poll_ms(kIdroidCallRinging) == 500, "a call polls at its own rate");
  check(idroid_call_poll_ms(-1) > 0 && idroid_call_poll_ms(kIdroidCallOffHook) > 0,
        "no cadence is zero");

  // The titles the window carries.
  check(idroid_call_show_for(kIdroidCallRinging) == kIdroidShowRinging, "ringing: its title");
  check(idroid_call_show_for(kIdroidCallOffHook) == kIdroidShowOffHook, "off hook: its title");
  check(idroid_call_show_for(kIdroidCallIdle) == kIdroidShowNothing, "idle: no title");

  printf("callpolicytest: %d failure(s)\n", failures);
  return failures == 0 ? 0 : 1;
}
