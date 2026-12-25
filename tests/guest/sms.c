// SPDX-License-Identifier: GPL-3.0-or-later

// mkdtemp is POSIX.1-2008, and the iOS SDK declares it only when the headers are asked for
// more than ISO C. Without this the guest build stops at the first mkdtemp (2026-12-24).
#define _POSIX_C_SOURCE 200809L
// mkdtemp is BSD here, not POSIX: asking for _POSIX_C_SOURCE alone puts the iOS SDK's headers
// at the POSIX level, which does not declare it, while the tests that compile without any define
// get Darwin's full set and do. Both are asked for, so the file builds here and on glibc.
#define _DARWIN_C_SOURCE 1
#define _DEFAULT_SOURCE 1

// sms-v1 as the guest reads it: a message the phone received, the answer to one the guest asked
// to send, and what the app writes when Android gave nothing. The writer is SmsRecord.java.
#include <stdio.h>
#include <stdlib.h>
#include <string.h>

#include "../../guest/sms/sms_in.h"
#include "../../guest/sms/sms_record.h"
#include "../../guest/sms/sms_wire.h"

static int failures;

typedef struct {
    int count;
    char names[4][IDLD_SMS_UUID];
    char uuids[4][IDLD_SMS_UUID];
} scan_state;

static int collect(void *context, const char *name, const idld_sms_record *record) {
    scan_state *state = context;
    if (state->count < 4) {
        idld_copy(state->names[state->count], IDLD_SMS_UUID, name);
        idld_copy(state->uuids[state->count], IDLD_SMS_UUID, record->uuid);
    }
    ++state->count;
    return 0;
}

static void write_file(const char *dir, const char *name, const char *text) {
    char path[512];
    snprintf(path, sizeof(path), "%s/%s", dir, name);
    FILE *file = fopen(path, "wb");
    if (!file) {
        fprintf(stderr, "sms test failed: cannot write %s\n", path);
        ++failures;
        return;
    }
    fwrite(text, 1, strlen(text), file);
    fclose(file);
}

static void expect_str(const char *field, const char *got, const char *want) {
    if (strcmp(got, want) != 0) {
        fprintf(stderr, "sms test failed: %s is \"%s\", not \"%s\"\n", field, got, want);
        ++failures;
    }
}

static void expect_int(const char *field, long long got, long long want) {
    if (got != want) {
        fprintf(stderr, "sms test failed: %s is %lld, not %lld\n", field, got, want);
        ++failures;
    }
}

int main(void) {
    // A message the phone received, with a body that holds a newline and a percent sign.
    idld_sms_record received;
    const char *in = "v1\n"
                     "dir=in\n"
                     "id=4242\n"
                     "addr=+962790000000\n"
                     "body=line one%0Aline two 100%25\n"
                     "ts=1766400000000\n"
                     "state=received\n";
    if (idld_sms_parse(in, strlen(in), &received) != 1) {
        fprintf(stderr, "sms test failed: no v1 line\n");
        ++failures;
    }
    expect_str("dir", received.direction, "in");
    expect_int("id", received.id, 4242);
    expect_str("addr", received.address, "+962790000000");
    expect_str("body", received.body, "line one\nline two 100%");
    expect_int("ts", received.timestamp, 1766400000000LL);
    expect_str("state", received.state, "received");

    // The answer to a request the guest made: the same name, the state Android reached.
    idld_sms_record sent;
    const char *out = "v1\ndir=out\naddr=12345\nbody=hello\nstate=sent\n";
    idld_sms_parse(out, strlen(out), &sent);
    expect_str("out dir", sent.direction, "out");
    expect_str("out state", sent.state, "sent");
    expect_str("out body", sent.body, "hello");
    expect_int("out id", sent.id, 0);

    // A failure is carried as a state, not as a missing file.
    idld_sms_record failed;
    const char *bad = "v1\ndir=out\naddr=12345\nbody=hi\nstate=failed: permission\n";
    idld_sms_parse(bad, strlen(bad), &failed);
    expect_str("failure", failed.state, "failed: permission");

    // Text that is not a record: no version line, so the reader says so.
    idld_sms_record none;
    memset(&none, 0, sizeof(none));
    if (idld_sms_parse("", 0, &none) != 0) {
        fprintf(stderr, "sms test failed: empty text claimed a version\n");
        ++failures;
    }
    expect_str("empty state", none.state, "received");
    expect_int("empty id", none.id, 0);

    // Numbers that do not parse keep the default rather than being trusted.
    idld_sms_record odd;
    const char *numbers = "v1\nid=notanumber\nts=-5\n";
    idld_sms_parse(numbers, strlen(numbers), &odd);
    expect_int("id unparsable", odd.id, 0);
    expect_int("negative ts", odd.timestamp, 0);

    // The writer names every record, and says why a send failed: both survive the round trip.
    idld_sms_record named;
    const char *full = "v1\ndir=in\nid=7\naddr=+9627\nbody=hi%0Athere\n"
                       "ts=1766400000000\nstate=received\nuuid=in-7\nreason=\n";
    if (idld_sms_parse(full, strlen(full), &named) != 1) {
        fprintf(stderr, "sms test failed: no v1 line in a named record\n");
        ++failures;
    }
    expect_str("uuid", named.uuid, "in-7");
    expect_str("reason", named.reason, "");
    expect_str("named body", named.body, "hi\nthere");

    idld_sms_record refused;
    const char *why = "v1\ndir=out\nuuid=r-1\nstate=failed\nreason=Radio is off\n";
    idld_sms_parse(why, strlen(why), &refused);
    expect_str("failed reason", refused.reason, "Radio is off");
    expect_str("failed uuid", refused.uuid, "r-1");

    // What sms-in/ holds: its records, in the order the directory gives them, and nothing of
    // what else may be in there.
    char dir[] = "/tmp/idroid-sms-XXXXXX";
    if (mkdtemp(dir) == NULL) {
        fprintf(stderr, "sms test failed: no temporary directory\n");
        ++failures;
    } else {
        write_file(dir, "in-11", "v1\ndir=in\nid=11\naddr=+9627\nbody=one\n"
                                 "ts=1766400000000\nstate=received\nuuid=in-11\n");
        // No uuid field: the file's name is the name the app gave the message.
        write_file(dir, "in-12", "v1\ndir=in\nid=12\naddr=+9627\nbody=two\n"
                                 "ts=1766400001000\nstate=received\n");
        write_file(dir, "not-a-record", "hello\n");
        scan_state state;
        memset(&state, 0, sizeof(state));
        if (idld_sms_in_scan(dir, collect, &state) != 2 || state.count != 2) {
            fprintf(stderr, "sms test failed: scanned %d records, not 2\n", state.count);
            ++failures;
        } else {
            int seen_uuid = 0;
            for (int i = 0; i < 2; ++i) {
                seen_uuid += strcmp(state.uuids[i], "in-11") == 0;
                seen_uuid += strcmp(state.uuids[i], "in-12") == 0;
            }
            if (seen_uuid != 2) {
                fprintf(stderr, "sms test failed: uuids are \"%s\" and \"%s\"\n",
                        state.uuids[0], state.uuids[1]);
                ++failures;
            }
        }
        if (idld_sms_in_scan("/tmp/idroid-sms-absent", collect, &state) != -1) {
            fprintf(stderr, "sms test failed: a missing directory scanned\n");
            ++failures;
        }
    }

    // A name is a file name, and it arrives from outside: both ends check it the same way, or
    // one of them writes where the other does not read.
    if (!idld_sms_valid_name("in-4242")) {
        fprintf(stderr, "sms test failed: an inbox name is not a name\n");
        ++failures;
    }
    if (!idld_sms_valid_name("out-4F2A-9C11") || !idld_sms_valid_name("a.b_c-d")) {
        fprintf(stderr, "sms test failed: a guest's name is not a name\n");
        ++failures;
    }
    const char *bad_names[] = {"", ".", "..", "../x", "a/b", "a\\b", ".taken", "a b", "a\nb",
                               "../../../Library/sms.db", NULL};
    for (int i = 0; bad_names[i] != NULL; ++i) {
        if (idld_sms_valid_name(bad_names[i])) {
            fprintf(stderr, "sms test failed: accepted a name: %s\n", bad_names[i]);
            ++failures;
        }
    }
    char long_name[IDLD_SMS_NAME_MAX + 8];
    memset(long_name, 'a', sizeof(long_name) - 1);
    long_name[sizeof(long_name) - 1] = '\0';
    if (idld_sms_valid_name(long_name)) {
        fprintf(stderr, "sms test failed: a name longer than %d was accepted\n", IDLD_SMS_NAME_MAX);
        ++failures;
    }

    // What the daemon writes, the app reads: a body that would forge a field stays one value.
    idld_sms_record wrote;
    idld_sms_defaults(&wrote);
    idld_copy(wrote.direction, sizeof(wrote.direction), "out");
    idld_copy(wrote.address, sizeof(wrote.address), "+962790000000");
    idld_copy(wrote.body, sizeof(wrote.body), "a=1\nb=2 100% done");
    idld_copy(wrote.state, sizeof(wrote.state), "submitted");
    idld_copy(wrote.uuid, sizeof(wrote.uuid), "out-1");
    idld_copy(wrote.reason, sizeof(wrote.reason), "");
    wrote.id = 4242;
    wrote.timestamp = 1766400000000LL;
    char encoded[IDLD_SMS_BODY * 4 + 512];
    size_t encoded_len = idld_sms_encode(&wrote, encoded, sizeof(encoded));
    if (encoded_len == 0) {
        fprintf(stderr, "sms test failed: the encoder wrote nothing\n");
        ++failures;
    } else {
        idld_sms_record read;
        if (idld_sms_parse(encoded, encoded_len, &read) != 1) {
            fprintf(stderr, "sms test failed: the encoder's text has no version line\n");
            ++failures;
        }
        expect_str("encoded dir", read.direction, "out");
        expect_str("encoded body", read.body, "a=1\nb=2 100% done");
        expect_str("encoded uuid", read.uuid, "out-1");
        expect_str("encoded state", read.state, "submitted");
        expect_int("encoded id", read.id, 4242);
        expect_int("encoded ts", read.timestamp, 1766400000000LL);
    }
    // Too small a buffer writes nothing rather than half a record.
    char tiny[16];
    if (idld_sms_encode(&wrote, tiny, sizeof(tiny)) != 0) {
        fprintf(stderr, "sms test failed: a record fit a buffer it cannot fit\n");
        ++failures;
    }

    if (failures) return 1;
    printf("done\n");
    return 0;
}
