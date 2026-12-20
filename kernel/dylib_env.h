// SPDX-License-Identifier: GPL-3.0-or-later
#pragma once
#include <string>
#include <string_view>

namespace idroid::dylib_env {

inline constexpr std::string_view kVar = "DYLD_INSERT_LIBRARIES=";

// The value `path` appended to a colon-separated DYLD_INSERT_LIBRARIES value: what is there is
// kept and keeps its order (dyld loads in that order), an empty entry is dropped because dyld
// reads it as a library named "", and a path already named is not added twice.
inline std::string append(const std::string_view existing_value, const std::string_view path) {
  std::string out;
  auto add = [&out](std::string_view part) {
    if (part.empty()) return;
    if (!out.empty()) out.push_back(':');
    out.append(part);
  };
  bool present = false;
  size_t start = 0;
  while (start <= existing_value.size()) {
    const size_t end = existing_value.find(':', start);
    const std::string_view part = existing_value.substr(
        start, end == std::string_view::npos ? std::string_view::npos : end - start);
    if (part == path) present = true;
    add(part);
    if (end == std::string_view::npos) break;
    start = end + 1;
  }
  if (!present) add(path);
  return out;
}

}  // namespace idroid::dylib_env
