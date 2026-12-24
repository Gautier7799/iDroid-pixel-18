// SPDX-License-Identifier: GPL-3.0-or-later

package dev.gautier7799.pixdroid;

import android.Manifest;
import android.content.Context;
import android.content.pm.PackageManager;
import android.os.Build;
import android.telecom.TelecomManager;

/**
 * The phone's own call control, through Android Telecom: answering a ringing call and ending one.
 *
 * iOS draws the call; the radio, the call and its audio stay Android's. This is the part of that
 * split that decides whether a request from the guest may be carried out - the decision is a
 * plain function so it can be held to its rules without a phone, and the Telecom call beside it
 * does nothing but what the decision allowed.
 */
final class CallControl {
    private CallControl() {
    }

    /** A ringing call may be answered when nothing is up and the permission is held. */
    static boolean mayAnswer(boolean ringing, boolean inCall, boolean allowed) {
        return ringing && !inCall && allowed;
    }

    /** Ending asks the same permission: Telecom answers a call nobody may end with a security error. */
    static boolean mayHangUp(boolean inCall, boolean allowed) {
        return inCall && allowed;
    }

    static boolean allowed(Context c) {
        return c.checkSelfPermission(Manifest.permission.ANSWER_PHONE_CALLS)
                == PackageManager.PERMISSION_GRANTED;
    }

    private static TelecomManager telecom(Context c) {
        return (TelecomManager) c.getSystemService(Context.TELECOM_SERVICE);
    }

    /** Answers the ringing call, or does nothing: true when Telecom was asked. */
    static boolean answer(Context c) {
        TelecomManager t = telecom(c);
        if (t == null || Build.VERSION.SDK_INT < Build.VERSION_CODES.O) return false;
        boolean inCall = t.isInCall();
        if (!mayAnswer(true, inCall, allowed(c))) return false;
        try {
            t.acceptRingingCall();
            return true;
        } catch (SecurityException e) {
            return false;
        }
    }

    /** Ends the call that is up, or does nothing: true when Telecom was asked. */
    static boolean hangUp(Context c) {
        TelecomManager t = telecom(c);
        if (t == null || Build.VERSION.SDK_INT < Build.VERSION_CODES.P) return false;
        if (!mayHangUp(t.isInCall(), allowed(c))) return false;
        try {
            t.endCall();
            return true;
        } catch (SecurityException e) {
            return false;
        }
    }
}
