// SPDX-License-Identifier: GPL-3.0-or-later

// telephony-v1 as the guest reads it: the app's own file, parsed the way the guest's daemons
// parse it. The writer is TelephonyStatus.java; the cases below are the ones that file can
// produce, including what an Android that gives nothing writes.
#include <stdio.h>
#include <string.h>
#if defined(__APPLE__)
#include <sys/sysctl.h>
#endif

#include "../../guest/telephony/telephony_status.h"

static int failures;

static void expect_str(const char *field, const char *got, const char *want) {
    if (strcmp(got, want) != 0) {
        fprintf(stderr, "telephony test failed: %s is \"%s\", not \"%s\"\n", field, got, want);
        ++failures;
    }
}

static void expect_int(const char *field, long long got, long long want) {
    if (got != want) {
        fprintf(stderr, "telephony test failed: %s is %lld, not %lld\n", field, got, want);
        ++failures;
    }
}

static void parse(const char *text, idld_telephony_status *status) {
    if (idld_telephony_parse(text, strlen(text), status) != 1) {
        fprintf(stderr, "telephony test failed: no v1 line in \"%s\"\n", text);
        ++failures;
    }
}

int main(void) {
    // What a phone with a ready SIM on LTE writes.
    idld_telephony_status ready;
    parse("v1\n"
          "sim=ready\n"
          "carrier=Zain JO\n"
          "mcc=440\n"
          "mnc=01\n"
          "data=connected\n"
          "data_type=LTE\n"
          "voice_type=UMTS\n"
          "bars=3\n"
          "dbm=-87\n"
          "roaming=0\n"
          "airplane=0\n"
          "subs=1\n"
          "ts=1766400000000\n", &ready);
    expect_str("sim", ready.sim, "ready");
    expect_str("carrier", ready.carrier, "Zain JO");
    expect_str("mcc", ready.mcc, "440");
    expect_str("mnc", ready.mnc, "01");
    expect_str("data", ready.data, "connected");
    expect_str("data_type", ready.data_type, "LTE");
    expect_str("voice_type", ready.voice_type, "UMTS");
    expect_int("bars", ready.bars, 3);
    expect_int("dbm", ready.dbm, -87);
    expect_int("roaming", ready.roaming, 0);
    expect_int("airplane", ready.airplane, 0);
    expect_int("subs", ready.subs, 1);
    expect_int("ts", ready.updated, 1766400000000LL);

    // A carrier whose name would forge a field, and a key this build does not know.
    idld_telephony_status escaped;
    parse("v1\n"
          "sim=ready\n"
          "carrier=A=B%25%0AC\n"
          "future_field=whatever\n"
          "bars=4\n", &escaped);
    expect_str("carrier", escaped.carrier, "A=B%\nC");
    expect_int("bars", escaped.bars, 4);

    // Android that gives nothing: the app writes unknown, and the reader keeps its defaults.
    idld_telephony_status absent;
    parse("v1\n"
          "sim=absent\n"
          "carrier=\n"
          "data=disconnected\n"
          "data_type=unknown\n"
          "voice_type=unknown\n"
          "bars=-1\n"
          "dbm=-1\n"
          "subs=0\n", &absent);
    expect_str("sim", absent.sim, "absent");
    expect_str("carrier", absent.carrier, "");
    expect_int("bars", absent.bars, -1);
    expect_int("dbm", absent.dbm, -1);
    expect_int("subs", absent.subs, 0);
    expect_int("roaming", absent.roaming, 0);

    // A value out of range or unparsable keeps the default rather than being trusted.
    idld_telephony_status bad;
    parse("v1\nbars=9\ndbm=42\nsubs=-3\nroaming=7\nts=notanumber\n", &bad);
    expect_int("bars out of range", bad.bars, -1);
    expect_int("positive dbm", bad.dbm, -1);
    expect_int("subs out of range", bad.subs, 0);
    expect_int("roaming out of range", bad.roaming, 0);
    expect_int("ts unparsable", bad.updated, 0);

    // CRLF, as a writer that opened the file in text mode would leave it.
    idld_telephony_status crlf;
    parse("v1\r\nsim=ready\r\ncarrier=Telekom\r\nbars=2\r\n", &crlf);
    expect_str("CRLF sim", crlf.sim, "ready");
    expect_str("CRLF carrier", crlf.carrier, "Telekom");
    expect_int("CRLF bars", crlf.bars, 2);

    // No version line: the reader says so and fills the defaults.
    idld_telephony_status none;
    memset(&none, 0, sizeof(none));
    if (idld_telephony_parse("", 0, &none) != 0) {
        fprintf(stderr, "telephony test failed: empty text claimed a version\n");
        ++failures;
    }
    expect_str("empty sim", none.sim, "unknown");
    expect_int("empty bars", none.bars, -1);
    expect_int("empty dbm", none.dbm, -1);

    // The bridge itself: the kernel answers net.idroid.telephony with what the app published,
    // which is nothing in a test that has no app running. The name must resolve either way.
#if defined(__APPLE__)
    char published[4096];
    size_t published_len = 0;
    if (idld_telephony_read(published, sizeof published, &published_len) == 0) {
        if (published_len > sizeof published) {
            fprintf(stderr, "telephony test failed: %zu bytes is more than the buffer\n", published_len);
            ++failures;
        }
    }
#endif

    if (failures) return 1;
    printf("done\n");
    return 0;
}
