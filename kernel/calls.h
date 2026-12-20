// SPDX-License-Identifier: GPL-3.0-or-later

// The phone's call state (Android's TelephonyManager), sent from the app over the battery link
// (hostlink.h) as an 8-byte 'IDCL' record: u32 magic, u32 state. ikernel keeps the latest in the
// shared arena, and a guest process reads it with sysctl("net.idroid.call"): u32 state, u32
// generation. Only the state crosses: no number, contact or subscriber id ever does.
#pragma once
#include <cstdint>

namespace idroid::calls {

// TelephonyManager.CALL_STATE_*: the values the app sends.
inline constexpr uint32_t kIdle = 0, kRinging = 1, kOffHook = 2;

// The shared state: made once, before the first fork.
void init();

// The app's latest state. A value outside the three is ignored.
void report(uint32_t state);

// The latest state and how many reports came before it; false before the first report.
bool latest(uint32_t* state, uint32_t* generation);

}  // namespace idroid::calls
