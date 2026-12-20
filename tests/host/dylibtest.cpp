// SPDX-License-Identifier: GPL-3.0-or-later

// kernel/macho.h: only a file dyld can load as a library is injected. Everything else - a
// truncated copy, a program, another architecture's file - leaves the process alone, which for
// SpringBoard is the difference between no banner and no home screen.
#include <cstdio>
#include <cstdlib>
#include <cstring>
#include <fcntl.h>
#include <unistd.h>

#include "../../kernel/macho.h"

using namespace idroid;

static int failures = 0;

static void check(bool cond, const char* msg) {
  printf("%s: %s\n", msg, cond ? "ok" : "FAILED");
  if (!cond) ++failures;
}

static void write_file(const char* path, const unsigned char* bytes, size_t n) {
  int fd = open(path, O_CREAT | O_TRUNC | O_WRONLY, 0644);
  if (fd < 0) { perror(path); abort(); }
  if (n && write(fd, bytes, n) != static_cast<ssize_t>(n)) { perror(path); abort(); }
  close(fd);
}

// The call site opens the file; what is tested here is the header's answer.
static bool is_dylib(const char* path) {
  int fd = open(path, O_RDONLY);
  if (fd < 0) return false;
  const bool library = macho::is_dylib(fd);
  close(fd);
  return library;
}

int main() {
  unsigned char header[32] = {0};
  const uint32_t magic64 = 0xfeedfacf, magic32 = 0xfeedface, dylib = 6, exec_type = 2;
  const char* path = "/tmp/idroid-dylibtest.bin";

  // MH_MAGIC_64, then cputype, cpusubtype, filetype at offset 12.
  const uint32_t arm64 = 0x0100000C, x86_64 = 0x01000007;

  memcpy(header, &magic64, 4);
  memcpy(header + 4, &arm64, 4);
  memcpy(header + 12, &dylib, 4);
  write_file(path, header, sizeof header);
  check(is_dylib(path), "an arm64 library is a library");

  memcpy(header + 4, &x86_64, 4);
  write_file(path, header, sizeof header);
  check(!is_dylib(path), "another architecture's library is not");

  memcpy(header + 4, &arm64, 4);

  memcpy(header + 12, &exec_type, 4);
  write_file(path, header, sizeof header);
  check(!is_dylib(path), "an executable is not");

  memcpy(header, &magic32, 4);
  memcpy(header + 12, &dylib, 4);
  write_file(path, header, sizeof header);
  check(!is_dylib(path), "a 32-bit file is not one this phone can load");

  memcpy(header, &magic64, 4);
  write_file(path, header, 8);
  check(!is_dylib(path), "a truncated file is not");

  write_file(path, header, 0);
  check(!is_dylib(path), "an empty file is not");

  check(!is_dylib("/tmp/idroid-dylibtest-missing"), "a file that is not there is not");

  unlink(path);
  printf("dylibtest: %d failure(s)\n", failures);
  return failures == 0 ? 0 : 1;
}
