// SPDX-License-Identifier: GPL-3.0-or-later

// kernel/dylib_env.h: the call banner is added to a program's DYLD_INSERT_LIBRARIES, never put
// in place of what a developer (or another of our adapters) already named there.
#include <cstdio>
#include <string>

#include "../../kernel/dylib_env.h"

using idroid::dylib_env::append;

static int failures = 0;

static void check(const std::string& got, const std::string& want, const char* msg) {
  const bool ok = got == want;
  printf("%s: %s%s%s\n", msg, ok ? "ok" : "FAILED", ok ? "" : " got ", ok ? "" : got.c_str());
  if (!ok) ++failures;
}

int main() {
  const std::string callui = "/usr/libexec/idroid-callui.dylib";
  const std::string other = "/usr/libexec/idroid-sensors.dylib";
  const std::string trace = "/usr/lib/libTrace.dylib";

  check(append("", callui), callui, "nothing there yet: the library alone");
  check(append(other, callui), other + ":" + callui, "one library: kept, and the banner after it");
  check(append(trace + ":" + other, callui), trace + ":" + other + ":" + callui,
        "several libraries: order kept");
  check(append(other + ":" + callui, callui), other + ":" + callui, "already there: not twice");
  check(append(callui, callui), callui, "already there alone: unchanged");
  check(append(other + "::", callui), other + ":" + callui, "an empty entry is dropped");
  check(append(":", callui), callui, "only an empty entry: the library alone");
  check(append(":", ""), "", "nothing to add and nothing there: empty");
  check(append(other + ":", callui), other + ":" + callui, "a trailing colon does not duplicate");

  printf("dylibenvtest: %d failure(s)\n", failures);
  return failures == 0 ? 0 : 1;
}
