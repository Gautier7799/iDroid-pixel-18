// SPDX-License-Identifier: GPL-3.0-or-later

#ifndef IDROID_TELEPHONY_PROTOCOL_H
#define IDROID_TELEPHONY_PROTOCOL_H

#include <stdbool.h>
#include <stdint.h>

#ifdef __cplusplus
extern "C" {
#endif

// Synthetic device node exposed by ikernel (kernel/bsd.cpp), bridged to Android's
// <home>/telephony.sock with SO_PEERCRED UID verification.
#define IDTL_DEVICE_PATH "/dev/idroid-telephony"

// Little-endian wire magic 'IDTL'.
#define IDTL_MAGIC 0x4C544449u
#define IDTL_PROTOCOL_VERSION 1u
#define IDTL_MAX_PAYLOAD (256u * 1024u)

// Domain masks (type & 0xFF00).
#define IDTL_DOMAIN_MASK 0xFF00u
#define IDTL_DOMAIN_SESSION 0x0000u
#define IDTL_DOMAIN_STATUS 0x0100u
#define IDTL_DOMAIN_SMS 0x0200u
#define IDTL_DOMAIN_CALL 0x0300u

// Length-prefixed frame header on telephony.sock (12 bytes, little-endian).
// All payloads in v1 are UTF-8 JSON objects.
struct __attribute__((packed)) idtl_header {
  uint32_t magic;   // IDTL_MAGIC
  uint16_t type;    // enum idtl_msg_type
  uint16_t flags;   // reserved (0 in v1)
  uint32_t length;  // payload length in bytes (<= IDTL_MAX_PAYLOAD)
};

_Static_assert(sizeof(struct idtl_header) == 12, "idtl_header must be 12 bytes");

enum idtl_msg_type {
  // 0x00xx: Session / control
  IDTL_MSG_HELLO = 0x0001,            // Guest -> Host: {"version":1,"capabilities":["status"]}
  IDTL_MSG_REQUEST_SNAPSHOT = 0x0002, // Guest -> Host: {}

  // 0x01xx: Cellular status (Host -> Guest; never carries real subscriber phone numbers or ICCIDs)
  // SIM_STATE: {"present":bool,"ready":bool,"slot":1,"dataReady":bool,
  //   "carrierName":"...","operatorName":"...","mcc":"...","mnc":"...",
  //   "servingMcc":"...","servingMnc":"...","isoCountry":"..."}
  IDTL_MSG_SIM_STATE = 0x0101,
  // SIGNAL_STATE: {"bars":-1..4,"maxBars":4,"dbm":-95,"inService":bool,"emergencyOnly":bool,
  //   "roaming":bool,"airplaneMode":bool}  (bars = -1 when unknown, 0..4 when measured)
  IDTL_MSG_SIGNAL_STATE = 0x0102,
  // DATA_STATUS: {"attached":bool,"cellularDataPossible":bool,"mobileDataEnabled":bool,
  //   "networkType":"5G+"|"5G"|"LTE"|"4G"|"3G"|"E"|"GPRS"|"NONE",
  //   "androidNetworkType":int,"overrideNetworkType":int,"roaming":bool}
  IDTL_MSG_DATA_STATUS = 0x0103,

  // 0x02xx: Text messages, both ways. A frame's payload is one sms-v1 record
  // (guest/sms/sms_record.h), not JSON: the same text is the file the spool keeps, so a frame
  // and a file cannot disagree about what a message is.
  IDTL_MSG_SMS_SEND = 0x0201,         // Guest -> Host: send this (uuid names the answer)
  IDTL_MSG_SMS_RESULT = 0x0202,       // Host -> Guest: one part's answer (uuid, state, reason)
  IDTL_MSG_SMS_INCOMING = 0x0203,     // Host -> Guest: the phone received this
  IDTL_MSG_SMS_ACK = 0x0204,          // Either way: queued by the host, or handed to iOS
  IDTL_MSG_SMS_SYNC = 0x0205,         // Guest -> Host: hand me what I missed
  IDTL_MSG_SMS_SYNC_RESULT = 0x0206,  // Host -> Guest: the spool, one message per frame

  // 0x03xx: Calls, both ways. The payloads are UTF-8 JSON. iOS draws the call and Android owns
  // it, so the guest asks and the host reports: nothing here makes a call on the guest side.
  //
  // DIAL: {"uuid":"...","number":"+9627..."}   the number as the guest dialed it
  // ANSWER, END: {"uuid":"..."}
  // RESULT: {"uuid":"...","ok":bool,
  //          "reason":""|"no-number"|"permission"|"no-sim"|"no-account"|"no-telecom"|"security"|"dialer-only"}
  IDTL_MSG_CALL_DIAL = 0x0301,    // Guest -> Host: place this call; uuid names the answer
  IDTL_MSG_CALL_ANSWER = 0x0302,  // Guest -> Host: answer the ringing call
  IDTL_MSG_CALL_END = 0x0303,     // Guest -> Host: end the call that is up
  IDTL_MSG_CALL_RESULT = 0x0304,  // Host -> Guest: the answer to one request
  // STATE: {"state":"idle"|"ringing"|"offhook"|"answered","number":"...","incoming":bool}
  IDTL_MSG_CALL_STATE = 0x0305,   // Host -> Guest: the radio as it changes
};

// Sends a framed message to the Android host over /dev/idroid-telephony.
bool idroid_telephony_send_frame(uint16_t type, uint16_t flags, const void *payload, uint32_t length);
bool idroid_telephony_send_json(uint16_t type, const char *utf8_json);

// Current SIM status snapshot maintained by ct_xpc_service.m (read-only for other modules).
struct idtl_sim_state {
  bool present;
  bool ready;
  bool data_ready;
  int slot;
  char carrier_name[128];
  char operator_name[128];
  char mcc[16];
  char mnc[16];
  char serving_mcc[16];
  char serving_mnc[16];
  char iso_country[16];
};

void idroid_telephony_get_sim_state(struct idtl_sim_state *out);

struct idtl_cell_state {
  int bars; // -1 = unknown, 0..4 = measured
  int max_bars;
  int dbm;
  bool in_service;
  bool emergency_only;
  bool roaming;
  bool airplane_mode;
  bool data_attached;
  bool cellular_data_possible;
  bool mobile_data_enabled;
  char network_type[32];
};

void idroid_telephony_get_cell_state(struct idtl_cell_state *out);

// Internal hooks for CoreTelephony status XPC modules (ct_xpc_service.m & ct_status_xpc.m).
void idroid_ct_xpc_init(void);
void idroid_ct_xpc_handle_frame(uint16_t type, uint16_t flags, const uint8_t *payload, uint32_t length);

// The SMS domain (IDTL_DOMAIN_SMS): the spool under the guest's Library, and the way into iOS's
// own messaging services. The spool is the durable half — a frame that is lost loses nothing,
// because the host keeps the file until the guest acknowledges it.
void idroid_ct_sms_init(void);
void idroid_ct_sms_handle_frame(uint16_t type, uint16_t flags, const uint8_t *payload, uint32_t length);
// Lists what this iOS offers for SMS (classes and selectors) and exits: the evidence a device
// run has to give before the delivery path can be written against it.
void idroid_ct_sms_probe(void);
void idroid_ct_xpc_on_disconnect(void);

// The call domain (IDTL_DOMAIN_CALL): the guest's way into the phone's own calls. True when the
// frame was written; the answer follows as IDTL_MSG_CALL_RESULT.
bool idroid_telephony_dial(const char *uuid, const char *number);
bool idroid_telephony_call_answer(const char *uuid);
bool idroid_telephony_call_end(const char *uuid);
void idroid_ct_call_init(void);
void idroid_ct_call_handle_frame(uint16_t type, uint16_t flags, const uint8_t *payload, uint32_t length);
void idroid_ct_status_xpc_init(void);

#ifdef __cplusplus
}
#endif

#endif  // IDROID_TELEPHONY_PROTOCOL_H
