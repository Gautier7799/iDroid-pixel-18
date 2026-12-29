// SPDX-License-Identifier: GPL-3.0-or-later

package dev.gautier7799.pixdroid;

import android.Manifest;
import android.content.Context;
import android.content.Intent;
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
        return ringing && allowed;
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
    static final String REFUSED_ACCOUNT = "no-account";
    static final String REFUSED_STATE = "no-call";
    static final String REFUSED_DIALER_ONLY = "dialer-only";

    private static final int MAX_NUMBER = 24;

    /** The number as Telecom takes it: digits, +, *, # and the pause/wait letters, nothing else. */
    static String normalize(String number) {
        if (number == null) return "";
        StringBuilder kept = new StringBuilder(number.length());
        for (int i = 0; i < number.length(); i++) {
            char ch = number.charAt(i);
            // The keypad of an Arabic phone types ٠١٢…: a number pasted from it is a number.
            if (ch >= '\u0660' && ch <= '\u0669') ch = (char) ('0' + (ch - '\u0660'));
            else if (ch >= '\u06F0' && ch <= '\u06F9') ch = (char) ('0' + (ch - '\u06F0'));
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

    /**
     * "" when the guest may place this call, else why not.
     *
     * The account is the one reason that cannot be found out from a dial: Telecom takes a request
     * with no PhoneAccount behind it and does nothing with it, which looks exactly like a button
     * that is not connected. It is asked before the call, not after.
     */
    static String refusal(String number, boolean simReady, boolean allowed, boolean accountReady) {
        if (!hasNumber(number)) return REFUSED_NUMBER;
        if (!allowed) return REFUSED_PERMISSION;
        if (!simReady) return REFUSED_SIM;
        if (!accountReady) return REFUSED_ACCOUNT;
        return "";
    }

    /** Whether Telecom has an account that can place a call at all. */
    static boolean accountReady(Context c) {
        TelecomManager t = telecom(c);
        if (t == null) return false;
        try {
            return !t.getCallCapablePhoneAccounts().isEmpty();
        } catch (SecurityException e) {
            // Reading the accounts needs the phone permission on some builds; the dial needs it
            // too, so the refusal says so on its own.
            return true;
        } catch (RuntimeException e) {
            return false;
        }
    }

    /** Whether a call is up, as Telecom knows it - the state, not a guess from a delay. */
    static boolean inCall(Context c) {
        TelecomManager t = telecom(c);
        if (t == null) return false;
        try {
            return t.isInCall();
        } catch (RuntimeException e) {
            return false;
        }
    }

    /** The refusal as the person reading it needs it, not as the protocol names it. */
    static String reason(String refusal) {
        switch (refusal == null ? "" : refusal) {
            case REFUSED_NUMBER: return "أدخل رقماً صالحاً";
            case REFUSED_PERMISSION: return "التطبيق لا يملك إذن الاتصال";
            case REFUSED_SIM: return "لا توجد شريحة جاهزة";
            case REFUSED_TELECOM: return "خدمة الاتصال في النظام غير متاحة";
            case REFUSED_SECURITY: return "النظام رفض المكالمة";
            case REFUSED_ACCOUNT: return "لا يوجد حساب اتصال (PhoneAccount) في النظام";
            case REFUSED_DIALER_ONLY: return "فُتحت لوحة الاتصال؛ اضغط اتصال لبدء المكالمة";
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
        String refusal = refusal(number, simReady(c), allowedToDial(c), accountReady(c));
        if (!refusal.isEmpty()) return refusal;
        try {
            t.placeCall(Uri.fromParts("tel", normalize(number), null), null);
            return "";
        } catch (SecurityException e) {
            return REFUSED_SECURITY;
        } catch (RuntimeException e) {
            // No dialer behind Telecom, or Android refused a call from the background: the
            // dialer Android itself has is asked, which is what a pixel's SIM answers to.
            return dialler(c, normalize(number));
        }
    }

    /**
     * The call placed by whichever dialer Android has, for when Telecom's placeCall raises.
     * ACTION_CALL places it; a phone with no dialer to place it makes ACTION_DIAL show the
     * number instead, which is still a call one tap away.
     */
    static String dialler(Context c, String digits) {
        if (digits.isEmpty()) return REFUSED_NUMBER;
        try {
            c.startActivity(new Intent(Intent.ACTION_CALL, Uri.fromParts("tel", digits, null))
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK));
            return "";
        } catch (SecurityException e) {
            return REFUSED_SECURITY;
        } catch (RuntimeException e) {
            try {
                c.startActivity(new Intent(Intent.ACTION_DIAL, Uri.fromParts("tel", digits, null))
                        .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK));
                return REFUSED_DIALER_ONLY;
            } catch (RuntimeException none) {
                return REFUSED_TELECOM;
            }
        }
    }

    static boolean allowed(Context c) {
        return c.checkSelfPermission(Manifest.permission.ANSWER_PHONE_CALLS)
                == PackageManager.PERMISSION_GRANTED;
    }

    private static TelecomManager telecom(Context c) {
        return (TelecomManager) c.getSystemService(Context.TELECOM_SERVICE);
    }

    /** Returns the precise reason an answer was refused, or empty when Telecom was asked. */
    static String answerRefusal(Context c) {
        TelecomManager t = telecom(c);
        if (t == null || Build.VERSION.SDK_INT < Build.VERSION_CODES.O) return REFUSED_TELECOM;
        if (!allowed(c)) return REFUSED_PERMISSION;
        TelephonyManager tm = (TelephonyManager) c.getSystemService(Context.TELEPHONY_SERVICE);
        boolean ringing = tm != null && tm.getCallState() == TelephonyManager.CALL_STATE_RINGING;
        if (!mayAnswer(ringing, t.isInCall(), true)) return REFUSED_STATE;
        try {
            t.acceptRingingCall();
            return "";
        } catch (SecurityException e) {
            return REFUSED_SECURITY;
        } catch (RuntimeException e) {
            return REFUSED_TELECOM;
        }
    }

    /** Boolean compatibility wrapper used by the floating call panel. */
    static boolean answer(Context c) {
        return answerRefusal(c).isEmpty();
    }

    /** Returns the precise reason an end request was refused, or empty when Telecom was asked. */
    static String hangUpRefusal(Context c) {
        TelecomManager t = telecom(c);
        if (t == null || Build.VERSION.SDK_INT < Build.VERSION_CODES.P) return REFUSED_TELECOM;
        if (!allowed(c)) return REFUSED_PERMISSION;
        if (!mayHangUp(t.isInCall(), true)) return REFUSED_STATE;
        try {
            t.endCall();
            return "";
        } catch (SecurityException e) {
            return REFUSED_SECURITY;
        } catch (RuntimeException e) {
            return REFUSED_TELECOM;
        }
    }

    /** Boolean compatibility wrapper used by the floating call panel. */
    static boolean hangUp(Context c) {
        return hangUpRefusal(c).isEmpty();
    }
}
