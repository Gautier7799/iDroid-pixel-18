// SPDX-License-Identifier: GPL-3.0-or-later

package dev.gautier7799.pixdroid;

/** The call states as Android numbers them, and the names a log carries instead of a number. */
public final class CallStatesTest {
    public static void main(String[] args) {
        if (CallStates.IDLE != 0) throw new AssertionError("TelephonyManager says idle is 0");
        if (CallStates.RINGING != 1) throw new AssertionError("TelephonyManager says ringing is 1");
        if (CallStates.OFFHOOK != 2) throw new AssertionError("TelephonyManager says offhook is 2");
        if (!"idle".equals(CallStates.name(0))) throw new AssertionError("0 is idle");
        if (!"ringing".equals(CallStates.name(1))) throw new AssertionError("1 is ringing");
        if (!"offhook".equals(CallStates.name(2))) throw new AssertionError("2 is offhook");
        if (!"idle".equals(CallStates.name(-1))) throw new AssertionError("an unknown state reads as idle");
        if (!"idle".equals(CallStates.name(99))) throw new AssertionError("a future state reads as idle");
        // The battery link's record: u32 'IDCL' little-endian, then the state.
        byte[] record = CallStates.record(CallStates.RINGING);
        if (record.length != 8) throw new AssertionError("a call record is 8 bytes");
        if ((record[0] & 0xff) != 'I' || (record[1] & 0xff) != 'D' || (record[2] & 0xff) != 'C'
                || (record[3] & 0xff) != 'L')
            throw new AssertionError("the magic is 'IDCL'");
        if ((record[4] & 0xff) != 1) throw new AssertionError("ringing is 1, after the magic");
        if ((record[5] & 0xff) != 0 || (record[6] & 0xff) != 0 || (record[7] & 0xff) != 0)
            throw new AssertionError("a state fits in one byte, little-endian");
        if ((CallStates.record(CallStates.IDLE)[4] & 0xff) != 0)
            throw new AssertionError("idle is 0");
        System.out.println("CallStatesTest: ok");
    }
}
