// SPDX-License-Identifier: GPL-3.0-or-later
package dev.gautier7799.pixdroid;

import java.util.Objects;

public final class SmsRecordTest {
    private static void check(boolean condition, String what) {
        if (!condition) throw new AssertionError(what);
    }

    private static SmsRecord sample() {
        SmsRecord record = new SmsRecord();
        record.direction = "in";
        record.id = 4242;
        record.address = "+962790000000";
        record.body = "line one\nline two 100%\nend";
        record.timestamp = 1766400000000L;
        record.state = "received";
        return record;
    }

    private static void roundTrip() {
        SmsRecord read = SmsRecord.decode(sample().encode());
        check(read != null, "a record reads back");
        check(Objects.equals(read.direction, "in"), "dir");
        check(read.id == 4242, "id");
        check(Objects.equals(read.address, "+962790000000"), "addr");
        check(Objects.equals(read.body, "line one\nline two 100%\nend"), "body: " + read.body);
        check(read.timestamp == 1766400000000L, "ts");
        check(Objects.equals(read.state, "received"), "state");
    }

    private static void bodies() {
        SmsRecord record = new SmsRecord();
        record.direction = "out";
        record.address = "12345";
        record.body = "  spaces kept  ";
        SmsRecord read = SmsRecord.decode(record.encode());
        check(Objects.equals(read.body, "  spaces kept  "), "spaces: \"" + read.body + "\"");
        check(Objects.equals(read.direction, "out"), "out direction");

        SmsRecord empty = new SmsRecord();
        empty.body = "";
        SmsRecord emptyRead = SmsRecord.decode(empty.encode());
        check(Objects.equals(emptyRead.body, ""), "an empty body stays empty");
        check(Objects.equals(emptyRead.state, "received"), "default state");

        check(SmsRecord.escape("%0A").equals("%250A"), "percent first");
        check(SmsRecord.unescape("%250A").equals("%0A"), "unescape percent first");
        check(SmsRecord.unescape("50%").equals("50%"), "a trailing percent is literal");
    }

    private static void foreign() {
        check(SmsRecord.decode(null) == null, "null is not a record");
        check(SmsRecord.decode("") == null, "empty is not a record");
        check(SmsRecord.decode("hello") == null, "text is not a record");
        check(SmsRecord.decode("v1\nno equals sign\n") != null, "a version alone is a record");
    }

    private static void values() {
        SmsRecord read = SmsRecord.decode("v1\nid=notanumber\nts=-5\ndir=out\nfuture=whatever\n");
        check(read.id == 0, "an unparsable id is 0");
        check(read.timestamp == 0, "a negative timestamp is 0");
        check(Objects.equals(read.direction, "out"), "dir");
        check(Objects.equals(read.address, ""), "missing address is empty");
    }

    public static void main(String[] args) {
        roundTrip();
        bodies();
        foreign();
        values();
        System.out.println("SmsRecordTest ok");
    }
}
