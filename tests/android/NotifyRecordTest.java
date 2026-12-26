// SPDX-License-Identifier: GPL-3.0-or-later
package dev.gautier7799.pixdroid;

/**
 * The text the app writes for a notification, byte for byte, and what the guest reads back from
 * it. tests/guest/notify.c holds the same text as its golden record: the two sides of the bridge
 * are pinned to one contract, so a change to the escaping or to a field name fails here first.
 */
public final class NotifyRecordTest {
    private static void check(boolean cond, String msg) {
        if (!cond) throw new AssertionError(msg);
    }

    private static void checkEquals(String want, String got, String msg) {
        if (!want.equals(got)) throw new AssertionError(msg + ": got \"" + got + "\", want \"" + want + "\"");
    }

    private static final String GOLDEN = "notify-v1\n"
            + "key=com.whatsapp|41|null\n"
            + "pkg=com.whatsapp\n"
            + "app=WhatsApp\n"
            + "title=Sara\n"
            + "text=50%25 off%0Asee you at 9\n"
            + "when=1798113600000\n"
            + "cat=msg\n"
            + "pri=2\n"
            + "ongoing=0\n";

    private static NotifyRecord whatsapp() {
        NotifyRecord record = new NotifyRecord();
        record.key = "com.whatsapp|41|null";
        record.pkg = "com.whatsapp";
        record.app = "WhatsApp";
        record.title = "Sara";
        record.text = "50% off\nsee you at 9";
        record.when = 1798113600000L;
        record.category = "msg";
        record.priority = 2;
        record.ongoing = false;
        return record;
    }

    private static void testTheText() {
        checkEquals(GOLDEN, whatsapp().encode(), "the record's text");
        checkEquals("notify-v1\n", new NotifyRecord().encode().substring(0, 10), "the version line");
    }

    private static void testReadBack() {
        NotifyRecord read = NotifyRecord.decode(GOLDEN);
        check(read != null, "the record did not read back");
        checkEquals("com.whatsapp|41|null", read.key, "key");
        checkEquals("com.whatsapp", read.pkg, "pkg");
        checkEquals("WhatsApp", read.app, "app");
        checkEquals("Sara", read.title, "title");
        checkEquals("50% off\nsee you at 9", read.text, "text");
        check(read.when == 1798113600000L, "when");
        checkEquals("msg", read.category, "cat");
        check(read.priority == 2, "priority");
        check(!read.ongoing, "ongoing");
        check(read.sameAs(whatsapp()), "what it read is what was written");
    }

    private static void testNotOurs() {
        check(NotifyRecord.decode(null) == null, "null read as a record");
        check(NotifyRecord.decode("v1\ndir=in\nid=1\n") == null, "another format read as ours");
        check(NotifyRecord.decode("notify-v1\npkg=com.whatsapp\n") != null,
                "a record with no key is still ours to read");
    }

    private static void testARedrawIsNotNews() {
        NotifyRecord first = whatsapp();
        NotifyRecord redraw = whatsapp();
        check(first.sameAs(redraw), "a redraw was news");
        redraw.text = "51% off";
        check(!first.sameAs(redraw), "a changed text was not news");
        redraw = whatsapp();
        redraw.when += 1;
        check(!first.sameAs(redraw), "a changed time was not news");
        check(!first.sameAs(null), "nothing was the same as something");
    }

    public static void main(String[] args) {
        testTheText();
        testReadBack();
        testNotOurs();
        testARedrawIsNotNews();
        System.out.println("NotifyRecordTest ok");
    }
}
