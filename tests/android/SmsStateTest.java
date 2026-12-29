// SPDX-License-Identifier: GPL-3.0-or-later
package dev.gautier7799.pixdroid;

import java.util.Objects;

public final class SmsStateTest {
    private static void check(boolean condition, String what) {
        if (!condition) throw new AssertionError(what);
    }

    private static void failures() {
        check(SmsState.isFailure(SmsState.failure("no service")), "a failure says so");
        check(Objects.equals(SmsState.reasonOf("failed: radio off"), "radio off"), "reason");
        check(Objects.equals(SmsState.reasonOf("sent"), "sent"), "a state is its own reason");
        check(Objects.equals(SmsState.reasonOf("failed: generic"), "generic"), "generic");
        check(!SmsState.isFailure("sent") && !SmsState.isFailure(null), "not failures");
    }

    private static void order() {
        String s = SmsState.PENDING;
        s = SmsState.advance(s, SmsState.SUBMITTED);
        check(Objects.equals(s, SmsState.SUBMITTED), "pending -> submitted");
        s = SmsState.advance(s, SmsState.SENT);
        check(Objects.equals(s, SmsState.SENT), "submitted -> sent");
        s = SmsState.advance(s, SmsState.DELIVERED);
        check(Objects.equals(s, SmsState.DELIVERED), "sent -> delivered");
        // A late part of the same news does not undo it.
        check(Objects.equals(SmsState.advance(s, SmsState.SENT), SmsState.DELIVERED), "late sent");
        check(Objects.equals(SmsState.advance(s, SmsState.SUBMITTED), SmsState.DELIVERED), "late submitted");
        check(Objects.equals(SmsState.advance(s, SmsState.failure("no service")), SmsState.DELIVERED),
                "a failure after the handset got it is stale");
        // A failure is final until the network takes the message.
        check(Objects.equals(SmsState.advance(SmsState.SUBMITTED, SmsState.failure("no service")),
                "failed: no service"), "submitted -> failed");
        check(Objects.equals(SmsState.advance("failed: no service", SmsState.SENT), "failed: no service"),
                "failed stays failed");
        check(Objects.equals(SmsState.advance(null, SmsState.SUBMITTED), SmsState.SUBMITTED), "from nothing");
        check(Objects.equals(SmsState.advance(SmsState.PENDING, null), SmsState.PENDING), "no news");
    }

    private static void ranks() {
        check(SmsState.rank(SmsState.PENDING) == 0, "pending rank");
        check(SmsState.rank(SmsState.SUBMITTED) == 1, "submitted rank");
        check(SmsState.rank(SmsState.SENT) == 2, "sent rank");
        check(SmsState.rank(SmsState.DELIVERED) == 3, "delivered rank");
        check(SmsState.rank("failed: x") == -1 && SmsState.rank(null) == -1, "off the line");
    }

    private static void names() {
        check(SmsState.validName("1756400000000-1766400000000"), "an inbox name");
        check(SmsState.validName("out-4F2A-9C11"), "a guest's name");
        check(SmsState.validName("a.b_c-d"), "the plain characters");
        for (String bad : new String[] {null, "", ".", "..", "../x", "a/b", "a\\b", ".taken", "..%2f", "a b",
                "x\n", "é", "aaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaa"}) {
            check(!SmsState.validName(bad), "rejected: " + bad);
        }
        check(!SmsState.validName("../../../../Library/sms.db"), "path traversal");
        check(!SmsState.validName("." + "1756400000000" + ".taken"), "the taken name is not a name");
    }

    private static void inboxNames() {
        check(Objects.equals(SmsState.inboxName(4242, 1766400000000L), "4242-1766400000000"), "inbox name");
        check(SmsState.validName(SmsState.inboxName(4242, 1766400000000L)), "an inbox name is valid");
    }

    private static void retries() {
        for (String reason : new String[] {"no service", "radio off", "generic", "null pdu", "limit exceeded", "timeout"}) {
            check(SmsState.retryable(SmsState.failure(reason)), "retried: " + reason);
        }
        for (String reason : new String[] {"permission", "fdn", "address", "empty", "no radio"}) {
            check(!SmsState.retryable(SmsState.failure(reason)), "not retried: " + reason);
        }
    }

    private static void onePart() {
        SmsState.Parts parts = new SmsState.Parts(1);
        check(Objects.equals(parts.state(), SmsState.SUBMITTED), "nothing answered yet");
        parts.record(0, SmsState.SENT, "");
        check(parts.complete() && Objects.equals(parts.state(), SmsState.SENT), "one part sent");
        parts.record(0, SmsState.DELIVERED, "");
        check(Objects.equals(parts.state(), SmsState.DELIVERED), "one part delivered");
    }

    private static void manyParts() {
        SmsState.Parts parts = new SmsState.Parts(3);
        parts.record(0, SmsState.SENT, "");
        check(!parts.complete() && Objects.equals(parts.state(), SmsState.SUBMITTED), "one of three");
        parts.record(1, SmsState.DELIVERED, "");
        check(!parts.complete(), "two of three");
        parts.record(2, SmsState.DELIVERED, "");
        check(parts.complete(), "three of three");
        // Not every part reached the handset, so the message was not delivered.
        check(Objects.equals(parts.state(), SmsState.SENT), "one sent, two delivered");
    }

    private static void onePartFails() {
        SmsState.Parts parts = new SmsState.Parts(3);
        parts.record(0, SmsState.SENT, "");
        parts.record(1, SmsState.failure("no service"), "");
        check(Objects.equals(parts.state(), "failed: no service"), "a part failed, the message failed");
        parts.record(2, SmsState.SENT, "");
        check(Objects.equals(parts.state(), "failed: no service"), "the rest arriving changes nothing");
        // A late success on the failed part does not undo the failure either.
        parts.record(1, SmsState.SENT, "");
        check(Objects.equals(parts.state(), "failed: no service"), "the failure keeps its first reason");
    }

    private static void duplicates() {
        SmsState.Parts parts = new SmsState.Parts(2);
        parts.record(0, SmsState.DELIVERED, "");
        parts.record(0, SmsState.SENT, "");
        check(Objects.equals(parts.state(), SmsState.SUBMITTED), "still waiting for the second");
        parts.record(1, SmsState.DELIVERED, "");
        check(Objects.equals(parts.state(), SmsState.DELIVERED), "a repeated report does not undo delivery");
        parts.record(-1, SmsState.SENT, "");
        parts.record(9, SmsState.SENT, "");
        check(Objects.equals(parts.state(), SmsState.DELIVERED), "parts that do not exist are ignored");
    }

    private static void restored() {
        SmsState.Parts parts = new SmsState.Parts(3, 0b011, 0b010, "");
        check(!parts.complete(), "restored: two of three answered");
        parts.record(2, SmsState.DELIVERED, "");
        check(Objects.equals(parts.state(), SmsState.SENT), "restored: one part only sent");
        SmsState.Parts failed = new SmsState.Parts(2, 0b11, 0b01, "radio off");
        check(Objects.equals(failed.state(), "failed: radio off"), "restored failure");
        check((new SmsState.Parts(0)).total == 1 && (new SmsState.Parts(99)).total == SmsState.MAX_PARTS,
                "parts are clamped to what a message can have");
    }

    public static void main(String[] args) {
        failures();
        order();
        ranks();
        names();
        inboxNames();
        retries();
        onePart();
        manyParts();
        onePartFails();
        duplicates();
        restored();
        System.out.println("SmsStateTest: ok");
    }
}
