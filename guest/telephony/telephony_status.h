// SPDX-License-Identifier: GPL-3.0-or-later
//
// telephony-v1, as the app writes it beside the root and as the guest's daemons read it. The
// writer is app/src/dev/gautier7799/pixdroid/TelephonyStatus.java; this reads the same format
// from the guest's side: the version line, then one key=value per line, %25/%0A/%0D escaped, a
// key this build does not know ignored and a value that does not parse left at its default.
#ifndef IDROID_TELEPHONY_STATUS_H
#define IDROID_TELEPHONY_STATUS_H

#include <stddef.h>
#include <string.h>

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

static void idld_telephony_copy(char *out, size_t cap, const char *value) {
    size_t size = strlen(value);
    if (size >= cap) size = cap - 1;
    memcpy(out, value, size);
    out[size] = '\0';
}

static void idld_telephony_unescape(const char *src, size_t len, char *out, size_t cap) {
    size_t used = 0;
    for (size_t i = 0; i < len && used + 1 < cap; ++i) {
        if (src[i] == '%' && i + 2 < len) {
            if (src[i + 1] == '2' && src[i + 2] == '5') { out[used++] = '%'; i += 2; continue; }
            if (src[i + 1] == '0' && src[i + 2] == 'A') { out[used++] = '\n'; i += 2; continue; }
            if (src[i + 1] == '0' && src[i + 2] == 'D') { out[used++] = '\r'; i += 2; continue; }
        }
        out[used++] = src[i];
    }
    out[used] = '\0';
}

static long long idld_telephony_number(const char *value, long long fallback, long long min,
        long long max) {
    long long parsed = 0;
    int negative = 0;
    const char *at = value;
    if (*at == '-') { negative = 1; ++at; }
    if (*at == '\0') return fallback;
    for (; *at; ++at) {
        if (*at < '0' || *at > '9') return fallback;
        parsed = parsed * 10 + (*at - '0');
        if (parsed > 1000000000000000LL) return fallback;
    }
    if (negative) parsed = -parsed;
    return parsed < min || parsed > max ? fallback : parsed;
}

// 1 when the text carried the v1 line, 0 otherwise; the fields are filled either way.
static int idld_telephony_parse(const char *text, size_t len, idld_telephony_status *out) {
    idld_telephony_defaults(out);
    int version = 0;
    size_t at = 0;
    while (at < len) {
        size_t end = at;
        while (end < len && text[end] != '\n') ++end;
        size_t line = at;
        size_t line_end = end;
        while (line_end > line && (text[line_end - 1] == '\r' || text[line_end - 1] == ' ')) --line_end;
        at = end + 1;
        if (line_end == line) continue;
        if (line_end - line == 2 && text[line] == 'v' && text[line + 1] == '1') {
            version = 1;
            continue;
        }
        size_t equals = line;
        while (equals < line_end && text[equals] != '=') ++equals;
        if (equals == line || equals == line_end) continue;
        const char *key = text + line;
        size_t key_len = equals - line;
        const char *value = text + equals + 1;
        size_t value_len = line_end - equals - 1;
        while (value_len > 0 && (*value == ' ' || *value == '\t')) { ++value; --value_len; }
        char decoded[IDLD_TELEPHONY_CARRIER];
        idld_telephony_unescape(value, value_len, decoded, sizeof(decoded));
#define IDLD_KEY(name) (key_len == sizeof(name) - 1 && memcmp(key, name, sizeof(name) - 1) == 0)
        if (IDLD_KEY("sim")) idld_telephony_copy(out->sim, sizeof(out->sim), decoded);
        else if (IDLD_KEY("carrier")) idld_telephony_copy(out->carrier, sizeof(out->carrier), decoded);
        else if (IDLD_KEY("mcc")) idld_telephony_copy(out->mcc, sizeof(out->mcc), decoded);
        else if (IDLD_KEY("mnc")) idld_telephony_copy(out->mnc, sizeof(out->mnc), decoded);
        else if (IDLD_KEY("data")) idld_telephony_copy(out->data, sizeof(out->data), decoded);
        else if (IDLD_KEY("data_type")) idld_telephony_copy(out->data_type, sizeof(out->data_type), decoded);
        else if (IDLD_KEY("voice_type")) idld_telephony_copy(out->voice_type, sizeof(out->voice_type), decoded);
        else if (IDLD_KEY("bars")) out->bars = (int) idld_telephony_number(decoded, -1, -1, 4);
        else if (IDLD_KEY("dbm")) out->dbm = (int) idld_telephony_number(decoded, -1, -200, 0);
        else if (IDLD_KEY("subs")) out->subs = (int) idld_telephony_number(decoded, 0, 0, 16);
        else if (IDLD_KEY("roaming")) out->roaming = (int) idld_telephony_number(decoded, 0, 0, 1);
        else if (IDLD_KEY("airplane")) out->airplane = (int) idld_telephony_number(decoded, 0, 0, 1);
        else if (IDLD_KEY("ts")) out->updated = idld_telephony_number(decoded, 0, 0, 1000000000000000LL);
#undef IDLD_KEY
    }
    return version;
}

#endif
