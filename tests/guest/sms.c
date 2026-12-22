// SPDX-License-Identifier: GPL-3.0-or-later

// sms-v1 as the guest reads it: a message the phone received, the answer to one the guest asked
// to send, and what the app writes when Android gave nothing. The writer is SmsRecord.java.
#include <stdio.h>
#include <string.h>

#include "../../guest/sms/sms_record.h"

static int failures;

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

    if (failures) return 1;
    printf("done\n");
    return 0;
}
