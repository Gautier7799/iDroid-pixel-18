// SPDX-License-Identifier: GPL-3.0-or-later

package dev.gautier7799.pixdroid;

public final class CallEventsTest {
    private static void is(int previous, int current, String expected) {
        String got = CallEvents.transition(previous, current);
        if (!expected.equals(got))
            throw new AssertionError(previous + " -> " + current + ": " + got + ", not " + expected);
    }

    public static void main(String[] args) {
        is(CallEvents.IDLE, CallEvents.RINGING, CallEvents.INCOMING);
        is(CallEvents.RINGING, CallEvents.OFFHOOK, CallEvents.ANSWERED);
        is(CallEvents.IDLE, CallEvents.OFFHOOK, CallEvents.OUTGOING);
        is(CallEvents.OFFHOOK, CallEvents.IDLE, CallEvents.DISCONNECTED);
        is(CallEvents.RINGING, CallEvents.IDLE, CallEvents.DISCONNECTED);   // a call that is not answered
        is(CallEvents.IDLE, CallEvents.IDLE, CallEvents.NONE);             // nothing changed
        is(CallEvents.OFFHOOK, CallEvents.RINGING, CallEvents.INCOMING);   // a second call arrives
        // The values are the platform's: a phone that renumbers them would send every event wrong.
        if (CallEvents.IDLE != 0 || CallEvents.RINGING != 1 || CallEvents.OFFHOOK != 2)
            throw new AssertionError("the call states are not TelephonyManager's");
        System.out.println("CallEventsTest: ok");
    }
}
