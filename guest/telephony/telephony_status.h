// SPDX-License-Identifier: GPL-3.0-or-later
//
// telephony-v1, as the app writes it beside the root and as the guest's daemons read it. The
// writer is app/src/dev/gautier7799/pixdroid/TelephonyStatus.java; the format's rules (the
// version line, escaping, unknown keys, defaults) are in guest/bridge/idld_text.h.
#ifndef IDROID_TELEPHONY_STATUS_H
#define IDROID_TELEPHONY_STATUS_H

#include <stddef.h>
#include <string.h>
#if defined(__APPLE__)
#include <sys/sysctl.h>
#endif

#include "../bridge/idld_text.h"

#define IDLD_TELEPHONY_SHORT 32
#define IDLD_TELEPHONY_CARRIER 64

typedef struct {
    char sim[IDLD_TELEPHONY_SHORT];         // "unknown" until a writer says otherwise
    char carrier[IDLD_TELEPHONY_CARRIER];   // the SIM's own name, else the network's
    char mcc[8];
    char mnc[8];
    char data[IDLD_TELEPHONY_SHORT];
    char data_type[IDLD_TELEPHONY_SHORT];
    char voice_type[IDLD_TELEPHONY_SHORT];
    int bars;        // 0..4, -1 unknown
    int dbm;         // negative, -1 unknown
    int subs;        // active subscriptions
    int roaming;
    int airplane;
    long long updated;  // epoch milliseconds
} idld_telephony_status;

static void idld_telephony_defaults(idld_telephony_status *status) {
    memset(status, 0, sizeof(*status));
    strcpy(status->sim, "unknown");
    strcpy(status->data, "unknown");
    strcpy(status->data_type, "unknown");
    strcpy(status->voice_type, "unknown");
    status->bars = -1;
    status->dbm = -1;
}

// What the app published, through the kernel's net.idroid.telephony: the file's bytes, without
// the guest needing a path to the host. 0 with *len filled when there is something to read, -1
// when the kernel or this system has nothing published.
#if defined(__APPLE__)
static int idld_telephony_read(char *out, size_t cap, size_t *len) {
    size_t size = cap;
    if (sysctlbyname("net.idroid.telephony", out, &size, NULL, 0) != 0) return -1;
    *len = size;
    return 0;
}
#endif

// 1 when the text carried the v1 line, 0 otherwise; the fields are filled either way.
static int idld_telephony_parse(const char *text, size_t len, idld_telephony_status *out) {
    idld_telephony_defaults(out);
    int version = 0;
    size_t at = 0;
    const char *key;
    size_t key_len;
    char value[IDLD_TELEPHONY_CARRIER];
    while (idld_next(text, len, &at, &version, &key, &key_len, value, sizeof(value))) {
        if (IDLD_KEY("sim")) idld_copy(out->sim, sizeof(out->sim), value);
        else if (IDLD_KEY("carrier")) idld_copy(out->carrier, sizeof(out->carrier), value);
        else if (IDLD_KEY("mcc")) idld_copy(out->mcc, sizeof(out->mcc), value);
        else if (IDLD_KEY("mnc")) idld_copy(out->mnc, sizeof(out->mnc), value);
        else if (IDLD_KEY("data")) idld_copy(out->data, sizeof(out->data), value);
        else if (IDLD_KEY("data_type")) idld_copy(out->data_type, sizeof(out->data_type), value);
        else if (IDLD_KEY("voice_type")) idld_copy(out->voice_type, sizeof(out->voice_type), value);
        else if (IDLD_KEY("bars")) out->bars = (int) idld_number(value, -1, -1, 4);
        else if (IDLD_KEY("dbm")) out->dbm = (int) idld_number(value, -1, -200, 0);
        else if (IDLD_KEY("subs")) out->subs = (int) idld_number(value, 0, 0, 16);
        else if (IDLD_KEY("roaming")) out->roaming = (int) idld_number(value, 0, 0, 1);
        else if (IDLD_KEY("airplane")) out->airplane = (int) idld_number(value, 0, 0, 1);
        else if (IDLD_KEY("ts")) out->updated = idld_number(value, 0, 0, 1000000000000000LL);
    }
    return version;
}

#endif
