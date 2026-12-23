// SPDX-License-Identifier: GPL-3.0-or-later
//
// sms-v1, as the app writes it: one message per file under sms-in/ (the phone received it) or
// sms-sent/ (the answer to what the guest asked for), and one request per file under sms-out/.
// The writer is app/src/dev/gautier7799/pixdroid/SmsRecord.java; the format's rules are in
// guest/bridge/idld_text.h.
#ifndef IDROID_SMS_RECORD_H
#define IDROID_SMS_RECORD_H

#include <stddef.h>
#include <string.h>

#include "../bridge/idld_text.h"

#define IDLD_SMS_SHORT 16
#define IDLD_SMS_STATE 32
#define IDLD_SMS_ADDRESS 64
#define IDLD_SMS_BODY 4096   // ten parts of a concatenated message, with room to spare
#define IDLD_SMS_UUID 64     // the guest's name for a request; in-<id> for a message received
#define IDLD_SMS_REASON 96   // why a send failed, in the radio's words

typedef struct {
    char direction[IDLD_SMS_SHORT];   // in: the phone received it, out: the guest asked for it
    long long id;                     // Android's message id, 0 when it has none
    char address[IDLD_SMS_ADDRESS];
    char body[IDLD_SMS_BODY];
    long long timestamp;              // epoch milliseconds
    char state[IDLD_SMS_STATE];       // received, sent, failed: ...
    char uuid[IDLD_SMS_UUID];         // the message's name: the file it came from
    char reason[IDLD_SMS_REASON];     // the radio's words for a failure
} idld_sms_record;

static void idld_sms_defaults(idld_sms_record *record) {
    memset(record, 0, sizeof(*record));
    strcpy(record->direction, "in");
    strcpy(record->state, "received");
}

// 1 when the text carried the v1 line, 0 otherwise; the fields are filled either way.
static int idld_sms_parse(const char *text, size_t len, idld_sms_record *out) {
    idld_sms_defaults(out);
    int version = 0;
    size_t at = 0;
    const char *key;
    size_t key_len;
    char value[IDLD_SMS_BODY];
    while (idld_next(text, len, &at, &version, &key, &key_len, value, sizeof(value))) {
        if (IDLD_KEY("dir")) idld_copy(out->direction, sizeof(out->direction), value);
        else if (IDLD_KEY("id")) out->id = idld_number(value, 0, 0, 1000000000000000LL);
        else if (IDLD_KEY("addr")) idld_copy(out->address, sizeof(out->address), value);
        else if (IDLD_KEY("body")) idld_copy(out->body, sizeof(out->body), value);
        else if (IDLD_KEY("ts")) out->timestamp = idld_number(value, 0, 0, 1000000000000000LL);
        else if (IDLD_KEY("state")) idld_copy(out->state, sizeof(out->state), value);
        else if (IDLD_KEY("uuid")) idld_copy(out->uuid, sizeof(out->uuid), value);
        else if (IDLD_KEY("reason")) idld_copy(out->reason, sizeof(out->reason), value);
    }
    return version;
}

#endif
