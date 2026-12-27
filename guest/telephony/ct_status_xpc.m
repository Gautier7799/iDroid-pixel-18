// SPDX-License-Identifier: GPL-3.0-or-later

// Raw XPC status listener for com.apple.commcenter.xpc (CTServerConnection).
//
// Answers read-only cellular data, registration, SIM, and carrier status queries used by
// SpringBoard and Control Center (such as the Cellular Data button state) from the live
// Android cellular snapshot maintained by ct_xpc_service.m.
//
// Private interface assumptions (verified on iOS 27.2.1 / 24B156):
//   - Mach service name: "com.apple.commcenter.xpc" (libxpc dictionary messages keyed by
//     "kRequest", returning a reply dictionary via xpc_dictionary_create_reply).
//   - Request/reply keys handled here are the read-only status probes observed from
//     SpringBoard / Control Center: kPacketGetProperty (kCellularDataEnabled/Capable/etc.),
//     kRegistrationGetProperty, kRegistrationProviderName, kGetDataStatus,
//     kSubscriberGetSimState, kSubscriberGetDualSimCapability, kSubscriberGetProperty,
//     kCarrierSettingsIsUimRequired, and kPacketSetPropertyWithReply.
//   - Unknown kRequest names are logged once and answered with kError=0 so future firmware
//     probes do not stall callers. Subscriber identifiers (ICCID) are strictly synthetic
//     and phone numbers are never exposed.
#import <Foundation/Foundation.h>
#include <errno.h>
#include <stdint.h>
#include <stdlib.h>
#include <string.h>
#include <strings.h>
#include <unistd.h>
#include <xpc/xpc.h>

#include "protocol.h"

// xpc_connection_create_mach_service exists in iOS libxpc at runtime (see guest/dns/idroid-dns.c)
// but is marked unavailable in the public iOS SDK headers.
extern xpc_connection_t idroid_xpc_mach_listener(const char *name, dispatch_queue_t targetq, uint64_t flags)
    __asm__("_xpc_connection_create_mach_service");

static const char kSyntheticIccid[] = "89000000000000000001";

static dispatch_queue_t gStatusQueue;
static xpc_connection_t gCommCenterListener;

static const char *registration_status_str(const struct idtl_cell_state *cell) {
  if (cell->airplane_mode) return "kCTRegistrationStatusNotRegistered";
  if (cell->emergency_only) return "kCTRegistrationStatusEmergencyOnly";
  if (cell->in_service) {
    return cell->roaming ? "kCTRegistrationStatusRegisteredRoaming"
                         : "kCTRegistrationStatusRegisteredHome";
  }
  return "kCTRegistrationStatusNotRegistered";
}

static void handle_registration_get_property(xpc_object_t reply) {
  struct idtl_sim_state sim;
  struct idtl_cell_state cell;
  idroid_telephony_get_sim_state(&sim);
  idroid_telephony_get_cell_state(&cell);

  const char *status = registration_status_str(&cell);
  bool dataAttached = !cell.airplane_mode && cell.in_service && cell.mobile_data_enabled && cell.data_attached;
  int displayBars = (cell.in_service && cell.bars >= 0) ? cell.bars : 0;

  xpc_dictionary_set_string(reply, "kRegistrationStatus", status);
  xpc_dictionary_set_string(reply, "kRegistrationDisplayStatus", status);
  xpc_dictionary_set_string(reply, "kRegistrationOperatorName",
                            sim.operator_name[0] ? sim.operator_name : sim.carrier_name);
  xpc_dictionary_set_string(reply, "kRegistrationProviderName",
                            sim.carrier_name[0] ? sim.carrier_name : sim.operator_name);
  const char *regMcc = sim.serving_mcc[0] ? sim.serving_mcc : (sim.mcc[0] ? sim.mcc : "310");
  const char *regMnc = sim.serving_mnc[0] ? sim.serving_mnc : (sim.mnc[0] ? sim.mnc : "410");
  xpc_dictionary_set_string(reply, "kRegistrationMCC", regMcc);
  xpc_dictionary_set_string(reply, "kRegistrationMNC", regMnc);
  xpc_dictionary_set_string(reply, "kRegistrationISOForMCC",
                            sim.iso_country[0] ? sim.iso_country : "us");
  xpc_dictionary_set_bool(reply, "kRegistrationEmergencyCallBackMode", false);
  xpc_dictionary_set_string(reply, "kRegistrationRAT", dataAttached ? cell.network_type : "NONE");
  xpc_dictionary_set_bool(reply, "kRegistrationIsDataAttached", dataAttached);
  xpc_dictionary_set_bool(reply, "kRegistrationIsInHomeCountry", !cell.roaming);
  xpc_dictionary_set_int64(reply, "kRegistrationSignalStrengthDisplayValue", displayBars);
  xpc_dictionary_set_int64(reply, "kRegistrationSignalStrengthMaxDisplayValue", cell.max_bars);
}

// MARK: - calls

// The Phone app in the guest places a call through CoreTelephony, and the request arrives here as
// another kRequest. Until this bridge existed the name fell into the unhandled branch and the call
// went nowhere; what the guest asks for is carried to the host, which places it through Android
// Telecom, and the reply says it was taken.

typedef enum {
  IDTL_CALL_NONE = 0,
  IDTL_CALL_DIAL,
  IDTL_CALL_ANSWER,
  IDTL_CALL_END,
  IDTL_CALL_OTHER,
} idtl_call_kind_t;

static char gLastCallUuid[64];

/** What a request name asks for, read without a table of every name firmware may send. */
static idtl_call_kind_t call_kind(const char *name) {
  if (!name || !name[0]) return IDTL_CALL_NONE;
  if (!strcmp(name, "kCallDial") || !strcmp(name, "kCallDialWithID") ||
      !strcmp(name, "kCallStartCall") || !strcmp(name, "kCallPlaceCall") || !strcmp(name, "kDial")) {
    return IDTL_CALL_DIAL;
  }
  if (!strcmp(name, "kCallAnswer") || !strcmp(name, "kAnswerCall") || !strcmp(name, "kAnswer")) {
    return IDTL_CALL_ANSWER;
  }
  if (!strcmp(name, "kCallEnd") || !strcmp(name, "kCallHangUp") || !strcmp(name, "kEndCall") ||
      !strcmp(name, "kDisconnectCall")) {
    return IDTL_CALL_END;
  }
  for (const char *p = name; p[0]; p++) {
    if ((p[0] == 'c' || p[0] == 'C') && !strncasecmp(p, "call", 4)) return IDTL_CALL_OTHER;
    if ((p[0] == 'd' || p[0] == 'D') && !strncasecmp(p, "dial", 4)) return IDTL_CALL_DIAL;
  }
  return IDTL_CALL_NONE;
}

/** The number a dial request carries, under any of the names a dictionary may key it by. */
static const char *call_number(xpc_object_t msg, char *out, size_t size) {
  static const char *keys[] = {
      "kCallNumber", "kNumber", "kDestination", "kAddress", "kPhoneNumber", "kDialString", "kDigits",
  };
  for (size_t i = 0; i < sizeof keys / sizeof keys[0]; i++) {
    const char *asText = xpc_dictionary_get_string(msg, keys[i]);
    if (asText && asText[0]) {
      snprintf(out, size, "%s", asText);
      return out;
    }
    if (xpc_dictionary_get_value(msg, keys[i]) != NULL &&
        xpc_get_type(xpc_dictionary_get_value(msg, keys[i])) == XPC_TYPE_INT64) {
      snprintf(out, size, "%lld", (long long)xpc_dictionary_get_int64(msg, keys[i]));
      return out;
    }
  }
  return NULL;
}

static const char *idtl_xpc_type_name(xpc_object_t value) {
  if (!value) return "null";
  xpc_type_t t = xpc_get_type(value);
  if (t == XPC_TYPE_STRING) return "string";
  if (t == XPC_TYPE_INT64) return "int64";
  if (t == XPC_TYPE_UINT64) return "uint64";
  if (t == XPC_TYPE_BOOL) return "bool";
  if (t == XPC_TYPE_DOUBLE) return "double";
  if (t == XPC_TYPE_DATA) return "data";
  if (t == XPC_TYPE_DICTIONARY) return "dict";
  if (t == XPC_TYPE_ARRAY) return "array";
  if (t == XPC_TYPE_UUID) return "uuid";
  if (t == XPC_TYPE_NULL) return "null";
  return "other";
}

/** Keys and XPC value types only — never values, numbers, or descriptions. */
static void log_keys(xpc_object_t msg) {
  NSMutableArray<NSString *> *fields = [NSMutableArray array];
  xpc_dictionary_apply(msg, ^bool(const char *key, xpc_object_t value) {
    [fields addObject:[NSString stringWithFormat:@"%s:%s", key ?: "?", idtl_xpc_type_name(value)]];
    return true;
  });
  NSLog(@"idroid-diag: commcenter keys=[%@]", [fields componentsJoinedByString:@", "]);
}

static const char *call_uuid(xpc_object_t msg, char *out, size_t size) {
  const char *given = xpc_dictionary_get_string(msg, "kCallUUID");
  if (!given || !given[0]) given = xpc_dictionary_get_string(msg, "kUUID");
  if (given && given[0]) snprintf(out, size, "%s", given);
  else snprintf(out, size, "%s", gLastCallUuid[0] ? gLastCallUuid : "");
  return out;
}

/** Carries a call request to the host and answers the guest with what happened. */
static void handle_call_request(const char *reqName, xpc_object_t msg, xpc_object_t reply) {
  static uint64_t seq;
  char number[64];
  char uuid[64];
  const char *found = call_number(msg, number, sizeof number);
  idtl_call_kind_t kind = call_kind(reqName);
  bool ok = false;

  NSLog(@"idroid-telephonyd: call request '%s' %s", reqName, found ? "carries a number" : "carries no number");
  log_keys(msg);

  if (kind == IDTL_CALL_DIAL) {
    if (!found) {
      xpc_dictionary_set_int64(reply, "kError", EINVAL);
      NSLog(@"idroid-telephonyd: dial without a number, not sent");
      return;
    }
    snprintf(uuid, sizeof uuid, "idroid-%d-%llu", (int)getpid(), (unsigned long long)++seq);
    ok = idroid_telephony_dial(uuid, number);
    if (ok) snprintf(gLastCallUuid, sizeof gLastCallUuid, "%s", uuid);
    xpc_dictionary_set_string(reply, "kCallUUID", uuid);
    xpc_dictionary_set_string(reply, "kUUID", uuid);
    xpc_dictionary_set_int64(reply, "kCallStatus", ok ? 1 : 0);
    xpc_dictionary_set_string(reply, "kCallState", ok ? "kCTCallStatusDialing" : "kCTCallStatusIdle");
  } else if (kind == IDTL_CALL_ANSWER || kind == IDTL_CALL_END) {
    call_uuid(msg, uuid, sizeof uuid);
    ok = kind == IDTL_CALL_ANSWER ? idroid_telephony_call_answer(uuid) : idroid_telephony_call_end(uuid);
    xpc_dictionary_set_string(reply, "kCallUUID", uuid);
    xpc_dictionary_set_int64(reply, "kCallStatus", ok ? 1 : 0);
    xpc_dictionary_set_string(reply, "kCallState",
                             kind == IDTL_CALL_ANSWER ? (ok ? "kCTCallStatusActive" : "kCTCallStatusIdle")
                                                      : "kCTCallStatusIdle");
  } else {
    // A call request with a name this bridge does not know: the keys above say what it was, and
    // the answer tells the guest it was taken so it waits for state instead of giving up.
    ok = true;
    xpc_dictionary_set_string(reply, "kCallUUID", gLastCallUuid);
    xpc_dictionary_set_int64(reply, "kCallStatus", 1);
  }
  xpc_dictionary_set_int64(reply, "kError", ok ? 0 : ENOTCONN);
  NSLog(@"idroid-telephonyd: call request '%s' -> %s", reqName, ok ? "sent to the phone" : "refused");
}

static void handle_commcenter_xpc_message(xpc_connection_t peer, xpc_object_t msg) {
  if (xpc_get_type(msg) != XPC_TYPE_DICTIONARY) return;
  const char *reqName = xpc_dictionary_get_string(msg, "kRequest");
  xpc_object_t reply = xpc_dictionary_create_reply(msg);
  if (!reply) return;

  if (reqName) {
    if (!strcmp(reqName, "kPacketGetProperty")) {
      struct idtl_sim_state sim;
      struct idtl_cell_state cell;
      idroid_telephony_get_sim_state(&sim);
      idroid_telephony_get_cell_state(&cell);
      bool dataEnabled = !cell.airplane_mode && cell.in_service && cell.mobile_data_enabled;
      xpc_dictionary_set_bool(reply, "kCellularDataEnabled", dataEnabled);
      xpc_dictionary_set_bool(reply, "kCellularDataCapable", sim.present && sim.ready);
      xpc_dictionary_set_bool(reply, "kCellularDataDisallow", false);
      xpc_dictionary_set_bool(reply, "kCellularDataHideIndicator", false);
      xpc_dictionary_set_bool(reply, "kCellularDataHideRatIndicator", false);
      xpc_dictionary_set_bool(reply, "kAirplaneMode", cell.airplane_mode);
      xpc_dictionary_set_int64(reply, "kError", 0);
    } else if (!strcmp(reqName, "kRegistrationGetProperty") ||
               !strcmp(reqName, "kRegistrationProviderName")) {
      handle_registration_get_property(reply);
    } else if (!strcmp(reqName, "kGetDataStatus")) {
      struct idtl_cell_state cell;
      idroid_telephony_get_cell_state(&cell);
      bool dataActive = !cell.airplane_mode && cell.in_service && cell.mobile_data_enabled && cell.data_attached;
      xpc_dictionary_set_bool(reply, "kCTRegistrationDataAttached", dataActive);
      xpc_dictionary_set_bool(reply, "kCTRegistrationDataActive", dataActive);
      xpc_dictionary_set_string(reply, "kCTRegistrationRadioAccessTechnology",
                                dataActive ? cell.network_type : "NONE");
    } else if (!strcmp(reqName, "kSubscriberGetSimState")) {
      struct idtl_sim_state sim;
      idroid_telephony_get_sim_state(&sim);
      xpc_dictionary_set_string(reply, "kSubscriberSimState",
                                sim.ready ? "kCTSIMSupportSIMStatusReady"
                                          : "kCTSIMSupportSIMStatusNotInserted");
    } else if (!strcmp(reqName, "kSubscriberGetDualSimCapability")) {
      xpc_dictionary_set_int64(reply, "kSubscriberDualSimCapability", 1);
    } else if (!strcmp(reqName, "kSubscriberGetProperty")) {
      struct idtl_sim_state sim;
      idroid_telephony_get_sim_state(&sim);
      xpc_dictionary_set_string(reply, "kSubscriberMCC", sim.mcc[0] ? sim.mcc : "310");
      xpc_dictionary_set_string(reply, "kSubscriberMNC", sim.mnc[0] ? sim.mnc : "410");
      xpc_dictionary_set_string(reply, "kSubscriberICCID", kSyntheticIccid);
    } else if (!strcmp(reqName, "kCarrierSettingsIsUimRequired")) {
      xpc_dictionary_set_bool(reply, "kCarrierSettingsUimRequired", false);
      xpc_dictionary_set_int64(reply, "kError", 0);
    } else if (!strcmp(reqName, "kPacketSetPropertyWithReply")) {
      xpc_dictionary_set_int64(reply, "kError", ENOTSUP);
    } else if (call_kind(reqName) != IDTL_CALL_NONE) {
      handle_call_request(reqName, msg, reply);
    } else {
      static NSMutableSet<NSString *> *loggedReqs;
      static dispatch_once_t once;
      dispatch_once(&once, ^{
        loggedReqs = [NSMutableSet set];
      });
      NSString *rn = [NSString stringWithUTF8String:reqName];
      if (![loggedReqs containsObject:rn]) {
        [loggedReqs addObject:rn];
        NSLog(@"idroid-telephonyd: UNHANDLED com.apple.commcenter.xpc kRequest='%s'", reqName);
        log_keys(msg);
      }
      xpc_dictionary_set_int64(reply, "kError", 0);
    }
  } else {
    // The keys and not the description: a request asking to dial carries a number, and a number in
    // a log is somebody's number.
    NSLog(@"idroid-telephonyd: com.apple.commcenter.xpc dict without kRequest");
    log_keys(msg);
  }

  xpc_connection_send_message(peer, reply);
}

void idroid_ct_status_xpc_init(void) {
  gStatusQueue = dispatch_queue_create("dev.idroid.telephonyd.status", DISPATCH_QUEUE_SERIAL);
  gCommCenterListener = idroid_xpc_mach_listener(
      "com.apple.commcenter.xpc", gStatusQueue, XPC_CONNECTION_MACH_SERVICE_LISTENER);
  if (!gCommCenterListener) {
    NSLog(@"idroid-telephonyd: failed to create com.apple.commcenter.xpc listener");
    return;
  }

  xpc_connection_set_event_handler(gCommCenterListener, ^(xpc_object_t event) {
    if (xpc_get_type(event) != XPC_TYPE_CONNECTION) return;
    xpc_connection_t peer = (xpc_connection_t)event;
    xpc_connection_set_target_queue(peer, gStatusQueue);
    xpc_connection_set_event_handler(peer, ^(xpc_object_t msg) {
      if (xpc_get_type(msg) == XPC_TYPE_DICTIONARY) {
        @autoreleasepool {
          handle_commcenter_xpc_message(peer, msg);
        }
      }
    });
    xpc_connection_resume(peer);
  });
  xpc_connection_resume(gCommCenterListener);
  NSLog(@"idroid-telephonyd: listening on com.apple.commcenter.xpc");
}
