// SPDX-License-Identifier: GPL-3.0-or-later

package dev.gautier7799.pixdroid;

import android.content.Context;
import android.telephony.PhoneStateListener;
import android.telephony.TelephonyManager;

/**
 * The phone's call, as four events: a call arrives, one is placed, one is answered, one ends.
 *
 * iOS draws the call and Android owns it, so what iOS needs from here is not a call object but
 * the moments: the state the radio reports, turned into the one event it means. The turning is a
 * plain function, held to its rules without a phone; the listener beside it does nothing but
 * hand it the states.
 */
final class CallEvents {
    interface Sink {
        void onCallEvent(String event, String number);
    }

    static final String INCOMING = "incoming";
    static final String OUTGOING = "outgoing";
    static final String ANSWERED = "answered";
    static final String DISCONNECTED = "disconnected";
    static final String NONE = "";

    // TelephonyManager's own values, which this class reads without a phone.
    static final int IDLE = 0;
    static final int RINGING = 1;
    static final int OFFHOOK = 2;

    private static PhoneStateListener listener;

    private CallEvents() {
    }

    /**
     * The event a change from one call state to another is: a ring is a call arriving, going
     * off hook is an answer when it rang and a call placed when it did not, and idle is the end
     * of whatever was up.
     */
    static String transition(int previous, int current) {
        if (previous == current) return NONE;
        switch (current) {
            case RINGING:
                return INCOMING;
            case OFFHOOK:
                return previous == RINGING ? ANSWERED : OUTGOING;
            case IDLE:
                return DISCONNECTED;
            default:
                return NONE;
        }
    }

    /** Starts reporting the phone's calls to {@code sink}: one listener, replaced if restarted. */
    static void start(Context c, Sink sink) {
        stop(c);
        TelephonyManager tm = (TelephonyManager) c.getSystemService(Context.TELEPHONY_SERVICE);
        if (tm == null) return;
        listener = new PhoneStateListener() {
            private int previous = IDLE;

            @Override public void onCallStateChanged(int state, String number) {
                String event = transition(previous, state);
                previous = state;
                if (!NONE.equals(event)) sink.onCallEvent(event, number);
            }
        };
        tm.listen(listener, PhoneStateListener.LISTEN_CALL_STATE);
    }

    static void stop(Context c) {
        if (listener == null) return;
        TelephonyManager tm = (TelephonyManager) c.getSystemService(Context.TELEPHONY_SERVICE);
        if (tm != null) tm.listen(listener, PhoneStateListener.LISTEN_NONE);
        listener = null;
    }
}
