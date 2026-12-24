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

    public static void main(String[] args) {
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
