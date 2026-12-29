// SPDX-License-Identifier: GPL-3.0-or-later
//
// notify-v1, as the app writes it: one notification per file, the text a person sees and never
// the extras. The writer is app/src/dev/gautier7799/pixdroid/NotifyRecord.java, and the fields
// and their escaping are that file's: a percent, a newline and a carriage return are the three a
// value cannot hold.
#ifndef IDROID_NOTIFY_RECORD_H
#define IDROID_NOTIFY_RECORD_H

#include <stddef.h>
#include <string.h>

#include "../bridge/idld_text.h"

#define IDLD_NOTIFY_NAME "notify-v1"
#define IDLD_NOTIFY_KEY 256     // package|id|tag
#define IDLD_NOTIFY_PKG 128
#define IDLD_NOTIFY_APP 128
#define IDLD_NOTIFY_TITLE 256
#define IDLD_NOTIFY_TEXT 1024
#define IDLD_NOTIFY_CAT 64

typedef struct {
    char key[IDLD_NOTIFY_KEY];      // package|id|tag: a repeat replaces the one before it
    char pkg[IDLD_NOTIFY_PKG];
    char app[IDLD_NOTIFY_APP];
    char title[IDLD_NOTIFY_TITLE];
    char text[IDLD_NOTIFY_TEXT];
    long long when;                 // epoch milliseconds
    char category[IDLD_NOTIFY_CAT]; // Android's Notification.category, may be empty
    int priority;                   // Android's Notification.priority, -2..2
    int ongoing;
} idld_notify_record;

static void idld_notify_defaults(idld_notify_record *record) {
    memset(record, 0, sizeof(*record));
}

// 1 when the text is a notify-v1 record with a key, 0 when it is not one of ours. The fields are
// filled either way, as the app wrote them: the version line is the first, and the rest is the
// bridge's own key=value lines, read with the same parser every other record is read with.
static int idld_notify_parse(const char *text, size_t len, idld_notify_record *out) {
    idld_notify_defaults(out);
    size_t first = 0;
    while (first < len && text[first] != '\n') ++first;
    size_t line_end = first;
    while (line_end > 0 && (text[line_end - 1] == '\r' || text[line_end - 1] == ' ')) --line_end;
    int version = line_end == sizeof(IDLD_NOTIFY_NAME) - 1 &&
                  memcmp(text, IDLD_NOTIFY_NAME, sizeof(IDLD_NOTIFY_NAME) - 1) == 0;

    size_t at = first < len ? first + 1 : len;
    int seen = 0;
    const char *key;
    size_t key_len;
    char value[IDLD_NOTIFY_TEXT];
    while (idld_next(text, len, &at, &seen, &key, &key_len, value, sizeof(value))) {
        if (IDLD_KEY("key")) idld_copy(out->key, sizeof(out->key), value);
        else if (IDLD_KEY("pkg")) idld_copy(out->pkg, sizeof(out->pkg), value);
        else if (IDLD_KEY("app")) idld_copy(out->app, sizeof(out->app), value);
        else if (IDLD_KEY("title")) idld_copy(out->title, sizeof(out->title), value);
        else if (IDLD_KEY("text")) idld_copy(out->text, sizeof(out->text), value);
        else if (IDLD_KEY("when")) out->when = idld_number(value, 0, 0, 1LL << 62);
        else if (IDLD_KEY("cat")) idld_copy(out->category, sizeof(out->category), value);
        else if (IDLD_KEY("pri")) out->priority = (int)idld_number(value, 0, -2, 2);
        else if (IDLD_KEY("ongoing")) out->ongoing = value[0] == '1';
    }
    return version && out->key[0] != '\0';
}

// True when the two show the same thing: a redraw of it is not a new notification. The app's
// NotifyRecord.sameAs says the same, and the guest asks before it posts one twice.
static int idld_notify_same(const idld_notify_record *a, const idld_notify_record *b) {
    if (!a || !b) return 0;
    return a->when == b->when && a->priority == b->priority && a->ongoing == b->ongoing &&
           strcmp(a->title, b->title) == 0 && strcmp(a->text, b->text) == 0 &&
           strcmp(a->app, b->app) == 0 && strcmp(a->pkg, b->pkg) == 0 &&
           strcmp(a->category, b->category) == 0;
}

#endif
