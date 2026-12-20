// SPDX-License-Identifier: GPL-3.0-or-later

package dev.gautier7799.pixdroid;

/**
 * The three call states Android reports, and their names.
 *
 * TelephonyManager.CALL_STATE_IDLE, _RINGING and _OFFHOOK are 0, 1 and 2; they are repeated here
 * so a host test can hold the mapping without the Android framework.
 */
final class CallStates {
    static final int IDLE = 0, RINGING = 1, OFFHOOK = 2;

    /** The record the battery link carries (kernel/hostlink.h): u32 'IDCL', u32 state. */
    static final int MAGIC = 0x4c434449;  // 'IDCL'

    private CallStates() {}

    /** The record as the 8 little-endian bytes the battery link sends. */
    static byte[] record(int state) {
        return java.nio.ByteBuffer.allocate(8).order(java.nio.ByteOrder.LITTLE_ENDIAN)
                .putInt(MAGIC).putInt(state).array();
    }

    /** idle, ringing or offhook: a name a log can carry without a number. */
    static String name(int state) {
        if (state == RINGING) return "ringing";
        if (state == OFFHOOK) return "offhook";
        return "idle";
    }
}
