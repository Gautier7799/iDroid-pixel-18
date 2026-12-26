// SPDX-License-Identifier: GPL-3.0-or-later

// Calls on the guest's side of the bridge: the guest asks the phone to place, answer or end one
// (IDTL_MSG_CALL_DIAL/ANSWER/END) and the phone reports the radio (IDTL_MSG_CALL_STATE).
//
// Android owns the call and its audio; iOS draws it. So there is no call object here and none is
// invented: what the guest keeps is the last answer and the last state the phone reported, and
// the ask functions below are what a Phone-app hook calls once idroid_telephony_dial is reached.
#import <Foundation/Foundation.h>
#include <dlfcn.h>
#include <pthread.h>
#include <stdio.h>
#include <string.h>

#include "protocol.h"

static pthread_mutex_t gCallLock = PTHREAD_MUTEX_INITIALIZER;
static char gCallState[16] = "idle";
static char gCallNumber[64];
static char gCallReason[32];

// Which of the dial entry points this image actually exports, asked once where the daemon
// starts: the log line is the evidence the Phone-app hook is written against, without anyone
// having to run a command on the phone.
static void log_dial_symbols(void) {
  static const char *names[] = {"CTCallDial", "CTCallDialWithID", "CTCALLDialWithID"};
  void *handle = dlopen("/System/Library/Frameworks/CoreTelephony.framework/CoreTelephony", RTLD_LAZY);
  if (handle == NULL) handle = dlopen("CoreTelephony", RTLD_LAZY);
  char found[96] = "";
  for (size_t i = 0; i < sizeof(names) / sizeof(names[0]); ++i) {
    if (handle != NULL && dlsym(handle, names[i]) != NULL) {
      if (found[0] != '\0') strlcat(found, ",", sizeof(found));
      strlcat(found, names[i], sizeof(found));
    }
  }
  NSLog(@"idroid-call: CoreTelephony %s; dial symbols: %s", handle ? "opened" : "not opened",
        found[0] != '\0' ? found : "none");
  if (handle) dlclose(handle);
}

void idroid_ct_call_init(void) {
  pthread_mutex_lock(&gCallLock);
  strlcpy(gCallState, "idle", sizeof(gCallState));
  gCallNumber[0] = '\0';
  gCallReason[0] = '\0';
  pthread_mutex_unlock(&gCallLock);
  log_dial_symbols();
}

// The number and the uuid go into JSON: a quote or a backslash in either must not end the string.
static void json_escape(const char *in, char *out, size_t size) {
  size_t o = 0;
  for (const char *p = in ? in : ""; *p && o + 7 < size; ++p) {
    unsigned char ch = (unsigned char)*p;
    if (ch == '"' || ch == '\\') {
      out[o++] = '\\';
      out[o++] = (char)ch;
    } else if (ch < 0x20) {
      o += (size_t)snprintf(out + o, size - o, "\\u%04x", ch);
    } else {
      out[o++] = (char)ch;
    }
  }
  out[o] = '\0';
}

static bool send_call(uint16_t type, const char *uuid, const char *number) {
  char escaped_uuid[128];
  char escaped_number[160];
  char json[320];
  json_escape(uuid, escaped_uuid, sizeof(escaped_uuid));
  if (number != NULL) {
    json_escape(number, escaped_number, sizeof(escaped_number));
    snprintf(json, sizeof(json), "{\"uuid\":\"%s\",\"number\":\"%s\"}", escaped_uuid, escaped_number);
  } else {
    snprintf(json, sizeof(json), "{\"uuid\":\"%s\"}", escaped_uuid);
  }
  return idroid_telephony_send_json(type, json);
}

bool idroid_telephony_dial(const char *uuid, const char *number) {
  if (uuid == NULL || uuid[0] == '\0' || number == NULL || number[0] == '\0') return false;
  return send_call(IDTL_MSG_CALL_DIAL, uuid, number);
}

bool idroid_telephony_call_answer(const char *uuid) {
  if (uuid == NULL || uuid[0] == '\0') return false;
  return send_call(IDTL_MSG_CALL_ANSWER, uuid, NULL);
}

bool idroid_telephony_call_end(const char *uuid) {
  if (uuid == NULL || uuid[0] == '\0') return false;
  return send_call(IDTL_MSG_CALL_END, uuid, NULL);
}

// A tiny reader for the two frames the host sends: {"uuid":"..","ok":true,"reason":".."} and
// {"state":"ringing","number":"..","incoming":true}. One level, string and bool only.
static bool json_string(const char *json, const char *key, char *out, size_t size) {
  char pattern[48];
  snprintf(pattern, sizeof(pattern), "\"%s\":\"", key);
  const char *at = strstr(json, pattern);
  if (at == NULL) return false;
  at += strlen(pattern);
  size_t o = 0;
  while (*at && *at != '"' && o + 1 < size) {
    if (*at == '\\' && at[1]) ++at;
    out[o++] = *at++;
  }
  out[o] = '\0';
  return true;
}

void idroid_ct_call_handle_frame(uint16_t type, uint16_t flags, const uint8_t *payload, uint32_t length) {
  (void)flags;
  if (payload == NULL || length == 0 || length >= IDTL_MAX_PAYLOAD) return;
  char json[512];
  uint32_t copy = length < sizeof(json) - 1 ? length : (uint32_t)sizeof(json) - 1;
  memcpy(json, payload, copy);
  json[copy] = '\0';

  if (type == IDTL_MSG_CALL_RESULT) {
    char uuid[64] = "";
    char reason[32] = "";
    json_string(json, "uuid", uuid, sizeof(uuid));
    json_string(json, "reason", reason, sizeof(reason));
    bool ok = strstr(json, "\"ok\":true") != NULL;
    pthread_mutex_lock(&gCallLock);
    strlcpy(gCallReason, reason, sizeof(gCallReason));
    pthread_mutex_unlock(&gCallLock);
    NSLog(@"idroid-call: result uuid=%s ok=%d reason=%s", uuid, ok ? 1 : 0, reason);
  } else if (type == IDTL_MSG_CALL_STATE) {
    char state[16] = "";
    char number[64] = "";
    json_string(json, "state", state, sizeof(state));
    json_string(json, "number", number, sizeof(number));
    pthread_mutex_lock(&gCallLock);
    strlcpy(gCallState, state, sizeof(gCallState));
    strlcpy(gCallNumber, number, sizeof(gCallNumber));
    pthread_mutex_unlock(&gCallLock);
    // The state is the evidence; the number is somebody's number, and a log is read by whoever
    // has the device next.
    NSLog(@"idroid-call: state=%s number=%s", state, number[0] != '\0' ? "known" : "none");
  }
}

// What this iOS offers for dialing: printed and done, the evidence the Phone-app hook has to be
// written against. Run it on the phone before the hook, so the symbol is not guessed.
void idroid_ct_call_probe(void) {
  static const char *names[] = {
      "CTCallDial",
      "CTCallDialWithID",
      "CTCALLDialWithID",
      "CTTelephonyCenterAddObserver",
  };
  void *handle = dlopen("/System/Library/Frameworks/CoreTelephony.framework/CoreTelephony", RTLD_LAZY);
  if (handle == NULL) handle = dlopen("CoreTelephony", RTLD_LAZY);
  printf("idroid-call-probe: CoreTelephony %s\n", handle ? "opened" : "not opened");
  for (size_t i = 0; i < sizeof(names) / sizeof(names[0]); ++i) {
    void *sym = handle ? dlsym(handle, names[i]) : NULL;
    printf("idroid-call-probe: %s %s\n", names[i],
           sym ? "present" : (handle ? "absent" : "unknown"));
  }
  if (handle) dlclose(handle);
}
