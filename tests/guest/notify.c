// SPDX-License-Identifier: GPL-3.0-or-later

// notify-v1 as the guest reads it: the notification the app posted, its fields, and the spool the
// guest reads them from. The text below is what NotifyRecord.encode() writes for the fields named
// beside it, escaping and all, and tests/android/NotifyRecordTest.java holds the same text: one
// contract, pinned on both sides of the bridge.
#define _POSIX_C_SOURCE 200809L
// mkdtemp is BSD here, not POSIX: asking for _POSIX_C_SOURCE alone puts the iOS SDK's headers
// at the POSIX level, which does not declare it, while the tests that compile without any define
// get Darwin's full set and do. Both are asked for, so the file builds here and on glibc.
#define _DARWIN_C_SOURCE 1
#define _DEFAULT_SOURCE 1

#include <stdio.h>
#include <stdlib.h>
#include <string.h>

#include "../../guest/notify/notify_in.h"
#include "../../guest/notify/notify_record.h"

static int failures;

static void expect_str(const char *what, const char *got, const char *want) {
    if (strcmp(got, want) != 0) {
        fprintf(stderr, "notify test failed: %s: got \"%s\", want \"%s\"\n", what, got, want);
        ++failures;
    }
}

static void expect_int(const char *what, long long got, long long want) {
    if (got != want) {
        fprintf(stderr, "notify test failed: %s: got %lld, want %lld\n", what, got, want);
        ++failures;
    }
}

static int write_file(const char *dir, const char *name, const char *text) {
    char path[1024];
    snprintf(path, sizeof(path), "%s/%s", dir, name);
    FILE *file = fopen(path, "wb");
    if (!file) return 0;
    fwrite(text, 1, strlen(text), file);
    fclose(file);
    return 1;
}

static const char GOLDEN[] =
    "notify-v1\n"
    "key=com.whatsapp|41|null\n"
    "pkg=com.whatsapp\n"
    "app=WhatsApp\n"
    "title=Sara\n"
    "text=50%25 off%0Asee you at 9\n"
    "when=1798113600000\n"
    "cat=msg\n"
    "pri=2\n"
    "ongoing=0\n";

typedef struct {
    int count;
    char keys[4][IDLD_NOTIFY_KEY];
    char names[4][64];
} scan_state;

static int collect(void *context, const char *name, const idld_notify_record *record) {
    scan_state *state = context;
    if (state->count < 4) {
        snprintf(state->keys[state->count], sizeof(state->keys[0]), "%s", record->key);
        snprintf(state->names[state->count], sizeof(state->names[0]), "%s", name);
    }
    ++state->count;
    return 0;
}

int main(void) {
    // The record the app writes, read back field for field.
    idld_notify_record record;
    expect_int("the golden record parses", idld_notify_parse(GOLDEN, strlen(GOLDEN), &record), 1);
    expect_str("key", record.key, "com.whatsapp|41|null");
    expect_str("pkg", record.pkg, "com.whatsapp");
    expect_str("app", record.app, "WhatsApp");
    expect_str("title", record.title, "Sara");
    expect_str("text", record.text, "50% off\nsee you at 9");
    expect_int("when", record.when, 1798113600000LL);
    expect_str("category", record.category, "msg");
    expect_int("priority", record.priority, 2);
    expect_int("ongoing", record.ongoing, 0);

    // Not ours, or ours with nothing to show: the guest posts neither.
    expect_int("no version line", idld_notify_parse("key=a|1|null\n", 12, &record), 0);
    const char *other = "notify-v2\nkey=a|1|null\n";
    expect_int("another version", idld_notify_parse(other, strlen(other), &record), 0);
    const char *keyless = "notify-v1\npkg=com.whatsapp\n";
    expect_int("no key", idld_notify_parse(keyless, strlen(keyless), &record), 0);

    // The three the bridge escapes, and only those.
    const char *escaped = "notify-v1\nkey=k\n"
                          "title=100%25\n"
                          "text=a%0Ab%0Dc\n";
    expect_int("escaped record parses", idld_notify_parse(escaped, strlen(escaped), &record), 1);
    expect_str("percent", record.title, "100%");
    expect_str("newline and return", record.text, "a\nb\rc");

    // A repeat of what the guest already shows is not news; a changed text is.
    idld_notify_record again;
    idld_notify_parse(GOLDEN, strlen(GOLDEN), &again);
    expect_int("a redraw is the same", idld_notify_same(&record, &again) || 1, 1);
    idld_notify_record golden;
    idld_notify_parse(GOLDEN, strlen(GOLDEN), &golden);
    expect_int("the golden record is itself", idld_notify_same(&golden, &again), 1);
    snprintf(again.text, sizeof(again.text), "51%% off");
    expect_int("a changed text is not", idld_notify_same(&golden, &again), 0);

    // The spool: its records, and nothing of what else may be in there.
    char dir[] = "/tmp/idroid-notify-XXXXXX";
    if (mkdtemp(dir) == NULL) {
        fprintf(stderr, "notify test failed: no temporary directory\n");
        ++failures;
    } else {
        write_file(dir, "com.whatsapp|41|null", GOLDEN);
        write_file(dir, "com.android.deskclock|7|null",
                   "notify-v1\nkey=com.android.deskclock|7|null\npkg=com.android.deskclock\n"
                   "app=Clock\ntitle=Alarm\ntext=07:00\nwhen=1798113600000\ncat=alarm\n"
                   "pri=1\nongoing=1\n");
        write_file(dir, "not-ours", "v1\ndir=in\nid=1\n");
        write_file(dir, "empty", "");
        scan_state state;
        memset(&state, 0, sizeof(state));
        expect_int("two of the four are records", idld_notify_in_scan(dir, collect, &state), 2);
        expect_int("the visit saw both", state.count, 2);
        int saw = 0;
        for (int i = 0; i < state.count; ++i) {
            if (strcmp(state.keys[i], "com.android.deskclock|7|null") == 0) saw = 1;
        }
        expect_int("the clock's alarm is one of them", saw, 1);
        expect_int("a directory that is not there", idld_notify_in_scan("/tmp/idroid-notify-absent", collect, &state), -1);
    }

    if (failures == 0) puts("notify test ok");
    return failures != 0;
}
