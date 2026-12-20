// SPDX-License-Identifier: GPL-3.0-or-later

// kernel/calls.cpp: the phone's call state kept in the shared arena. Nothing before the first
// report; a state reported twice counts once; a value outside the three is dropped; the count
// moves only when the state does.
#include <cstdarg>
#include <cstdio>
#include <cstdlib>

#include "../../kernel/calls.h"
#include "../../kernel/shm.h"

namespace idroid {
void logf(const char* fmt, ...) {
  va_list ap;
  va_start(ap, fmt);
  vfprintf(stderr, fmt, ap);
  va_end(ap);
  fputc('\n', stderr);
}
[[noreturn]] void fatal(const char* fmt, ...) {
  va_list ap;
  va_start(ap, fmt);
  vfprintf(stderr, fmt, ap);
  va_end(ap);
  fputc('\n', stderr);
  abort();
}
}  // namespace idroid

using namespace idroid;

static int failures = 0;

static void check(bool cond, const char* msg) {
  printf("%s: %s\n", msg, cond ? "ok" : "FAILED");
  if (!cond) ++failures;
}

int main() {
  shm::init();
  calls::init();
  uint32_t state = 99, generation = 99;
  check(!calls::latest(&state, &generation), "nothing before the first report");

  calls::report(calls::kRinging);
  check(calls::latest(&state, &generation) && state == calls::kRinging && generation == 1,
        "the first report is kept, counted once");

  calls::report(calls::kRinging);
  check(calls::latest(&state, &generation) && generation == 1, "the same state counts once");

  calls::report(calls::kOffHook);
  check(calls::latest(&state, &generation) && state == calls::kOffHook && generation == 2,
        "a change moves the state and the count");

  calls::report(7);
  check(calls::latest(&state, &generation) && state == calls::kOffHook && generation == 2,
        "a value outside the three is dropped");

  calls::report(calls::kIdle);
  check(calls::latest(&state, &generation) && state == calls::kIdle && generation == 3,
        "the call ending is a state too");

  printf("callstest: %d failure(s)\n", failures);
  return failures == 0 ? 0 : 1;
}
