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

    private CallStates() {}

    /** idle, ringing or offhook: a name a log can carry without a number. */
    static String name(int state) {
        if (state == RINGING) return "ringing";
        if (state == OFFHOOK) return "offhook";
        return "idle";
    }
}
