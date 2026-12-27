// SPDX-License-Identifier: GPL-3.0-or-later

package dev.gautier7799.pixdroid;

public final class CallControlTest {
    private static void answer(boolean ringing, boolean inCall, boolean allowed, boolean expected) {
        boolean got = CallControl.mayAnswer(ringing, inCall, allowed);
        if (got != expected)
            throw new AssertionError("answer ringing=" + ringing + " inCall=" + inCall
                    + " allowed=" + allowed + ": " + got + ", not " + expected);
    }

    private static void hangUp(boolean inCall, boolean allowed, boolean expected) {
        boolean got = CallControl.mayHangUp(inCall, allowed);
        if (got != expected)
            throw new AssertionError("hang up inCall=" + inCall + " allowed=" + allowed
                    + ": " + got + ", not " + expected);
    }

    private static void number(String input, String normalized, boolean dialable) {
        String got = CallControl.normalize(input);
        if (!got.equals(normalized))
            throw new AssertionError("normalize " + input + ": " + got + ", not " + normalized);
        if (CallControl.hasNumber(input) != dialable)
            throw new AssertionError("hasNumber " + input + ": not " + dialable);
    }

    private static void refusal(String input, boolean sim, boolean allowed, String expected) {
        String got = CallControl.refusal(input, sim, allowed, true);
        if (!got.equals(expected))
            throw new AssertionError("refusal " + input + " sim=" + sim + " allowed=" + allowed
                    + ": " + got + ", not " + expected);
    }

    public static void main(String[] args) {
        // What the guest's keypad sends, and what Telecom is given.
        number("+962 79 123 4567", "+962791234567", true);
        number("079-123-4567", "0791234567", true);
        number("(079) 123 4567", "0791234567", true);
        number("*100#", "*100#", true);
        // An Arabic keypad types ٠١٢…; those are digits, and a dial from them goes ahead.
        number("\u0660\u0661\u0662\u0663\u0664\u0665\u0666\u0667\u0668\u0669", "0123456789", true);
        number("\u0664\u0665\u0666 \u0661\u0662\u0663", "456123", true);
        number("\u06F1\u06F2\u06F3", "123", true);
        number("", "", false);
        number("abc", "", false);
        number("1", "1", false);                       // one digit is not a number
        number("1234567890123456789012345678", "1234567890123456789012345678", false);  // too long

        // Why a dial does not go ahead, in the order the guest is told.
        refusal("", true, true, CallControl.REFUSED_NUMBER);
        refusal("+962791234567", true, false, CallControl.REFUSED_PERMISSION);
        refusal("+962791234567", false, true, CallControl.REFUSED_SIM);
        refusal("+962791234567", true, true, "");
        // A call Telecom cannot carry is refused before the dial, where it can be said out loud.
        String noAccount = CallControl.refusal("+962791234567", true, true, false);
        if (!CallControl.REFUSED_ACCOUNT.equals(noAccount)) {
            throw new AssertionError("no account should be its own refusal: " + noAccount);
        }
        answer(true, false, true, true);      // a ringing call, nothing up, permitted
        answer(true, true, true, false);      // a second call must not be answered over the first
        answer(false, false, true, false);    // nothing is ringing
        answer(true, false, false, false);    // without the permission Telecom would refuse anyway
        hangUp(true, true, true);
        hangUp(false, true, false);           // nothing to end
        hangUp(true, false, false);           // without the permission
        System.out.println("CallControlTest: ok");
    }
}
