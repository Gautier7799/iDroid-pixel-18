// SPDX-License-Identifier: GPL-3.0-or-later

package dev.gautier7799.pixdroid;

import android.Manifest;
import android.content.Context;
import android.content.pm.PackageManager;
import android.net.Uri;
import android.os.Build;
import android.telecom.TelecomManager;
import android.telephony.TelephonyManager;

/**
 * The phone's own call control, through Android Telecom: placing a call, answering a ringing one
 * and ending one.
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

    /** Why a dial is refused, as the guest is told it: "" when it may go ahead. */
    static final String REFUSED_NUMBER = "no-number";
    static final String REFUSED_PERMISSION = "permission";
    static final String REFUSED_SIM = "no-sim";
    static final String REFUSED_TELECOM = "no-telecom";
    static final String REFUSED_SECURITY = "security";
    static final String REFUSED_STATE = "no-call";

    private static final int MAX_NUMBER = 24;

    /** The number as Telecom takes it: digits, +, *, # and the pause/wait letters, nothing else. */
    static String normalize(String number) {
        if (number == null) return "";
        StringBuilder kept = new StringBuilder(number.length());
        for (int i = 0; i < number.length(); i++) {
            char ch = number.charAt(i);
            if ((ch >= '0' && ch <= '9') || ch == '+' || ch == '*' || ch == '#' || ch == ',' || ch == ';') {
                kept.append(ch);
            }
        }
        return kept.toString();
    }

    /** A number Telecom can dial: two digits at least, and nothing longer than a phone number. */
    static boolean hasNumber(String number) {
        String kept = normalize(number);
        if (kept.isEmpty() || kept.length() > MAX_NUMBER) return false;
        int digits = 0;
        for (int i = 0; i < kept.length(); i++) {
            char ch = kept.charAt(i);
            if (ch >= '0' && ch <= '9') ++digits;
        }
        return digits >= 2;
    }

    /** "" when the guest may place this call, else why not. */
    static String refusal(String number, boolean simReady, boolean allowed) {
        if (!hasNumber(number)) return REFUSED_NUMBER;
        if (!allowed) return REFUSED_PERMISSION;
        if (!simReady) return REFUSED_SIM;
        return "";
    }

    /** The refusal as the person reading it needs it, not as the protocol names it. */
    static String reason(String refusal) {
        switch (refusal == null ? "" : refusal) {
            case REFUSED_NUMBER: return "أدخل رقماً صالحاً";
            case REFUSED_PERMISSION: return "التطبيق لا يملك إذن الاتصال";
            case REFUSED_SIM: return "لا توجد شريحة جاهزة";
            case REFUSED_TELECOM: return "خدمة الاتصال في النظام غير متاحة";
            case REFUSED_SECURITY: return "النظام رفض المكالمة";
            default: return "لا توجد مكالمة للرد عليها أو إنهائها";
        }
    }

    /** Whether a SIM is there to carry the call. */
    static boolean simReady(Context c) {
        TelephonyManager tm = (TelephonyManager) c.getSystemService(Context.TELEPHONY_SERVICE);
        return tm != null && tm.getSimState() == TelephonyManager.SIM_STATE_READY;
    }

    static boolean allowedToDial(Context c) {
        return c.checkSelfPermission(Manifest.permission.CALL_PHONE) == PackageManager.PERMISSION_GRANTED;
    }

    /**
     * Places the call through Telecom. "" when Telecom was asked, else the reason it was not:
     * no number, no permission, no SIM, no Telecom, or a security refusal.
     */
    static String dial(Context c, String number) {
        TelecomManager t = telecom(c);
        if (t == null || Build.VERSION.SDK_INT < Build.VERSION_CODES.LOLLIPOP_MR1) return REFUSED_TELECOM;
        String refusal = refusal(number, simReady(c), allowedToDial(c));
        if (!refusal.isEmpty()) return refusal;
        try {
            t.placeCall(Uri.fromParts("tel", normalize(number), null), null);
            return "";
        } catch (SecurityException e) {
            return REFUSED_SECURITY;
        } catch (RuntimeException e) {
            // No dialer behind Telecom, or Android refused a call from the background.
            return REFUSED_TELECOM;
        }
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
