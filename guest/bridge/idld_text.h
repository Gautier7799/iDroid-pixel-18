// SPDX-License-Identifier: GPL-3.0-or-later
//
// The text the app and the guest exchange: a version line, then one key=value per line, with
// %25, %0A and %0D escaped so a value can hold a percent sign or a newline without forging a
// field. The writers are the app's own (TelephonyStatus.java, SmsRecord.java); this is the
// reader both of the guest's parsers share.
#ifndef IDROID_BRIDGE_TEXT_H
#define IDROID_BRIDGE_TEXT_H

#include <stddef.h>
#include <string.h>

static void idld_copy(char *out, size_t cap, const char *value) {
    size_t size = strlen(value);
    if (size >= cap) size = cap - 1;
    memcpy(out, value, size);
    out[size] = '\0';
}

static void idld_unescape(const char *src, size_t len, char *out, size_t cap) {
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

static long long idld_number(const char *value, long long fallback, long long min, long long max) {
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

// The next key=value line: 1 with key, key_len and the decoded value, 0 at the end. The version
// line sets *version and is not returned; a line with no '=' is skipped.
static int idld_next(const char *text, size_t len, size_t *at, int *version,
        const char **key, size_t *key_len, char *value, size_t cap) {
    while (*at < len) {
        size_t end = *at;
        while (end < len && text[end] != '\n') ++end;
        size_t line = *at;
        size_t line_end = end;
        while (line_end > line && (text[line_end - 1] == '\r' || text[line_end - 1] == ' ')) --line_end;
        *at = end + 1;
        if (line_end == line) continue;
        if (line_end - line == 2 && text[line] == 'v' && text[line + 1] == '1') {
            *version = 1;
            continue;
        }
        size_t equals = line;
        while (equals < line_end && text[equals] != '=') ++equals;
        if (equals == line || equals == line_end) continue;
        size_t value_len = line_end - equals - 1;
        const char *raw = text + equals + 1;
        while (value_len > 0 && (*raw == ' ' || *raw == '\t')) { ++raw; --value_len; }
        *key = text + line;
        *key_len = equals - line;
        idld_unescape(raw, value_len, value, cap);
        return 1;
    }
    return 0;
}

#define IDLD_KEY(name) (key_len == sizeof(name) - 1 && memcmp(key, name, sizeof(name) - 1) == 0)

#endif
