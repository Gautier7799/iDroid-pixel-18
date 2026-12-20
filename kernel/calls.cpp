// SPDX-License-Identifier: GPL-3.0-or-later

#include "calls.h"

#include <atomic>
#include <new>

#include "log.h"
#include "shm.h"

namespace idroid::calls {
namespace {

struct Shared {
  shm::Lock lock;
  std::atomic<uint32_t> generation{0};
  uint32_t state = kIdle;
  bool reported = false;
};
Shared* g_shared = nullptr;

}  // namespace

void init() { g_shared = new (shm::alloc(sizeof(Shared))) Shared(); }

void report(uint32_t state) {
  if (!g_shared || state > kOffHook) return;
  bool changed;
  {
    shm::Hold hold(g_shared->lock);
    changed = !g_shared->reported || g_shared->state != state;
    if (!changed) return;
    g_shared->state = state;
    g_shared->reported = true;
    g_shared->generation.fetch_add(1, std::memory_order_release);
  }
  // The state's name is all this log carries.
  logf("ikernel: calls: %s", state == kRinging ? "ringing" : state == kOffHook ? "off hook" : "idle");
}

bool latest(uint32_t* state, uint32_t* generation) {
  if (!g_shared) return false;
  shm::Hold hold(g_shared->lock);
  if (!g_shared->reported) return false;
  *state = g_shared->state;
  *generation = g_shared->generation.load(std::memory_order_relaxed);
  return true;
}

}  // namespace idroid::calls
