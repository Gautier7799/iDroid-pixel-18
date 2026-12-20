// SPDX-License-Identifier: GPL-3.0-or-later
#pragma once
#include <fcntl.h>
#include <unistd.h>

#include <cstdint>
#include <cstring>

namespace idroid::macho {
// Whether dyld can load this file as a library. Injecting anything else faults the process at
// exec, and the process that gets this library is SpringBoard, which is the home screen: the check
// is the header's magic and file type, not a loader.
inline bool is_dylib(const char* host_path) {
  int fd = open(host_path, O_RDONLY | O_CLOEXEC);
  if (fd < 0) return false;
  unsigned char h[16];
  ssize_t n = read(fd, h, sizeof h);
  close(fd);
  if (n < 16) return false;
  uint32_t magic, filetype;
  memcpy(&magic, h, 4);
  memcpy(&filetype, h + 12, 4);
  return magic == 0xfeedfacfu && filetype == 6u;  // MH_MAGIC_64, MH_DYLIB
}
}  // namespace idroid::macho
