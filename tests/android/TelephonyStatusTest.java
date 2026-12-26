// SPDX-License-Identifier: GPL-3.0-or-later
package dev.gautier7799.pixdroid;

import java.util.Objects;

public final class TelephonyStatusTest {
    private static void check(boolean condition, String what) {
        if (!condition) throw new AssertionError(what);
    }

    private static TelephonyStatus sample() {
        TelephonyStatus status = new TelephonyStatus();
        status.sim = "ready";
        status.carrier = "Zain JO";
        status.mcc = "440";
        status.mnc = "01";
        status.data = "connected";
        status.dataType = "LTE";
        status.voiceType = "UMTS";
        status.bars = 3;
        status.dbm = -87;
        status.roaming = false;
        status.airplane = false;
        status.subscriptions = 2;
        status.updated = 1766400000000L;
        return status;
    }

    private static void roundTrip() {
        TelephonyStatus read = TelephonyStatus.decode(sample().encode());
        TelephonyStatus expected = sample();
        check(Objects.equals(read.sim, expected.sim), "sim");
        check(Objects.equals(read.carrier, expected.carrier), "carrier");
        check(Objects.equals(read.mcc, expected.mcc), "mcc");
        check(Objects.equals(read.mnc, expected.mnc), "mnc");
        check(Objects.equals(read.data, expected.data), "data");
        check(Objects.equals(read.dataType, expected.dataType), "data_type");
        check(Objects.equals(read.voiceType, expected.voiceType), "voice_type");
        check(read.bars == expected.bars, "bars");
        check(read.dbm == expected.dbm, "dbm");
        check(read.roaming == expected.roaming, "roaming");
        check(read.airplane == expected.airplane, "airplane");
        check(read.subscriptions == expected.subscriptions, "subs");
        check(read.updated == expected.updated, "ts");
    }

    // A carrier's name is the one field a phone's owner sets: it must survive a newline, a
    // percent sign and an equals sign without forging a field of its own.
    private static void escaping() {
        TelephonyStatus status = new TelephonyStatus();
        status.carrier = "A=B%\nC";
        String text = status.encode();
        TelephonyStatus read = TelephonyStatus.decode(text);
        check(Objects.equals(read.carrier, "A=B%\nC"), "escaped carrier: " + read.carrier);
        check(read.mcc.isEmpty(), "the escaped newline did not become a field");
        check(TelephonyStatus.escape("%0A").equals("%250A"), "percent first");
        check(TelephonyStatus.unescape("%250A").equals("%0A"), "unescape percent first");
        check(TelephonyStatus.unescape("100%").equals("100%"), "a trailing percent is literal");
    }

    private static void unknownKeys() {
        TelephonyStatus read = TelephonyStatus.decode(
                "v2\nsim=absent\nfuture_field=whatever\nbars=2\ncarrier=Telia\n");
        check(Objects.equals(read.sim, "absent"), "sim from a newer version");
        check(Objects.equals(read.carrier, "Telia"), "carrier");
        check(read.bars == 2, "bars");
        check(Objects.equals(read.data, TelephonyStatus.UNKNOWN), "missing data stays unknown");
        check(read.dbm == -1, "missing dbm stays -1");
    }

    private static void badValues() {
        TelephonyStatus read = TelephonyStatus.decode(
                "v1\nbars=9\ndbm=42\nsubs=-3\nroaming=7\nts=notanumber\n");
        check(read.bars == -1, "bars out of range");
        check(read.dbm == -1, "a positive dBm is impossible");
        check(read.subscriptions == 0, "subs out of range");
        check(!read.roaming, "roaming out of range");
        check(read.updated == 0, "ts unparsable");
        TelephonyStatus empty = TelephonyStatus.decode("");
        check(Objects.equals(empty.sim, TelephonyStatus.UNKNOWN), "empty sim");
        check(empty.bars == -1 && empty.dbm == -1 && empty.subscriptions == 0, "empty numbers");
        check(TelephonyStatus.decode(null) != null, "null text");
    }

    private static void lineEndings() {
        TelephonyStatus read = TelephonyStatus.decode("v1\r\nsim=ready\r\ncarrier=Telekom\r\nbars=4\r\n");
        check(Objects.equals(read.sim, "ready"), "CRLF sim value");
        check(Objects.equals(read.carrier, "Telekom"), "CRLF carrier");
        check(read.bars == 4, "CRLF bars");
    }

    public static void main(String[] args) {
        roundTrip();
        escaping();
        unknownKeys();
        badValues();
        lineEndings();
        System.out.println("TelephonyStatusTest ok");
    }
}
