// SPDX-License-Identifier: GPL-3.0-or-later
#pragma once
#include <fcntl.h>
#include <string_view>
#include <unistd.h>

#include <cstdint>
#include <cstring>

#include "trap.h"

namespace idroid::panel {
// The container UUID changes when fwprep stages a system app. A user-installed
// app can share its executable name, so also check the firmware app identifier.
inline bool motion_client(const char* path) {
  const std::string_view exe(path);
  const char* expected;
  if (exe.ends_with("/Compass.app/Compass")) expected = "com.apple.compass";
  else if (exe.ends_with("/Measure.app/Measure")) expected = "com.apple.measure";
  else return false;
  char identifier[64];
  return trap::entitlement(path, "application-identifier", identifier, sizeof identifier) &&
         std::string_view(identifier) == expected;
}
// SpringBoard shows the call banner (guest/panel/Call.m). The firmware's own, not a copy a user
// installed: the same executable name, its own container, and no business drawing a banner.
inline bool springboard(const char* path) {
  const std::string_view exe(path);
  if (!exe.ends_with("/CoreServices/SpringBoard.app/SpringBoard")) return false;
  char identifier[64];
  return trap::entitlement(path, "application-identifier", identifier, sizeof identifier) &&
         std::string_view(identifier) == "com.apple.springboard";
}
}  // namespace idroid::panel
