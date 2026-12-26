// SPDX-License-Identifier: GPL-3.0-or-later
//
// The rules both ends of the SMS bridge keep: what may name a file under sms-in/, sms-out/ and
// sms-sent/, and how a record is written back out. SmsRecord.java writes the same text, so the
// two encoders must agree byte for byte; a test holds them against the reader in idld_text.h.
#ifndef IDROID_SMS_WIRE_H
#define IDROID_SMS_WIRE_H

#include <stddef.h>
#include <stdio.h>
#include <string.h>

#include "sms_record.h"

#define IDLD_SMS_NAME_MAX 64

// A name is a file name, and it arrives from outside this app (a broadcast extra, a frame, a
// directory listing), so nothing in it may leave the directory it names: no separator, no
// "..", nothing that starts with the dot the taken and temporary names use.
static int idld_sms_valid_name(const char *name) {
  if (name == NULL) return 0;
  size_t len = strlen(name);
  if (len == 0 || len > IDLD_SMS_NAME_MAX) return 0;
  if (name[0] == '.') return 0;
  if (strstr(name, "..") != NULL) return 0;
  for (size_t i = 0; i < len; ++i) {
    char c = name[i];
    int plain = (c >= 'a' && c <= 'z') || (c >= 'A' && c <= 'Z') || (c >= '0' && c <= '9') ||
                c == '-' || c == '_' || c == '.';
    if (!plain) return 0;
  }
  return 1;
}

// %25, %0A and %0D, as idld_text.h reads them: a body may hold a percent sign or a newline
// without forging a field.
static size_t idld_sms_escape(char *out, size_t cap, const char *value) {
  size_t used = 0;
  if (value == NULL) value = "";
  for (const char *at = value; *at; ++at) {
    const char *piece = NULL;
    char plain[2] = {*at, '\0'};
    if (*at == '%') piece = "%25";
    else if (*at == '\n') piece = "%0A";
    else if (*at == '\r') piece = "%0D";
    else piece = plain;
    for (const char *p = piece; *p; ++p) {
      if (used + 1 >= cap) {
        out[used] = '\0';
        return used;
      }
      out[used++] = *p;
    }
  }
  out[used] = '\0';
  return used;
}

// One line of the record, escaped. The writer skips nothing, so both ends see the same fields
// in the same order whichever of them wrote the text.
static size_t idld_sms_append(char *out, size_t cap, size_t used, const char *text) {
  if (used >= cap) return cap;
  size_t len = strlen(text);
  if (used + len >= cap) {
    out[cap - 1] = '\0';
    return cap;
  }
  memcpy(out + used, text, len);
  out[used + len] = '\0';
  return used + len;
}

static size_t idld_sms_field(char *out, size_t cap, size_t used, const char *key, const char *value) {
  char escaped[IDLD_SMS_BODY * 3 + 1];
  idld_sms_escape(escaped, sizeof(escaped), value);
  used = idld_sms_append(out, cap, used, key);
  used = idld_sms_append(out, cap, used, "=");
  used = idld_sms_append(out, cap, used, escaped);
  return idld_sms_append(out, cap, used, "\n");
}

// The record as the text both ends read. Returns the length written, 0 when it does not fit.
static size_t idld_sms_encode(const idld_sms_record *record, char *out, size_t cap) {
  if (record == NULL || out == NULL || cap < 16) return 0;
  char number[32];
  size_t used = 0;
  out[0] = '\0';
  used = idld_sms_append(out, cap, used, "v1\n");
  used = idld_sms_field(out, cap, used, "dir", record->direction);
  snprintf(number, sizeof(number), "%lld", record->id);
  used = idld_sms_field(out, cap, used, "id", number);
  used = idld_sms_field(out, cap, used, "addr", record->address);
  used = idld_sms_field(out, cap, used, "body", record->body);
  snprintf(number, sizeof(number), "%lld", record->timestamp);
  used = idld_sms_field(out, cap, used, "ts", number);
  used = idld_sms_field(out, cap, used, "state", record->state);
  used = idld_sms_field(out, cap, used, "uuid", record->uuid);
  used = idld_sms_field(out, cap, used, "reason", record->reason);
  if (used >= cap) {
    out[0] = '\0';
    return 0;
  }
  return used;
}

#endif
