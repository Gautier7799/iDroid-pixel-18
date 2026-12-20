// SPDX-License-Identifier: GPL-3.0-or-later

package dev.gautier7799.pixdroid;

import android.Manifest;
import android.app.Activity;
import android.content.Context;
import android.content.pm.PackageManager;
import android.os.Build;
import android.telephony.PhoneStateListener;
import android.telephony.TelephonyCallback;
import android.telephony.TelephonyManager;
import android.util.Log;

/**
 * The phone's calls as Android reports them: idle, ringing, off hook.
 *
 * It only watches. A call is placed, answered and ended by Android's own telephony; nothing here
 * touches the modem, dials, answers or keeps a number, and the state is all it holds. Registered
 * only while Pixdroid is in front, so a call that arrives in the background costs nothing.
 */
final class CallLink {
    private static final String TAG = "Pixdroid";
    static final int REQUEST = 42;                        // Activity.requestPermissions' code
    private static final String ASKED = "calls-asked";    // the "panel" preferences' key

    private static Object listener;   // the TelephonyCallback or the PhoneStateListener
    private static Context where;     // where the battery link is, while listening
    private static TelephonyManager telephony;
    private static boolean callback;  // the listener is a TelephonyCallback (Android 12 and on)
    private static int state = CallStates.IDLE;

    private CallLink() {}

    /** idle, ringing or offhook: the state as a name, in a log that carries no number. */
    static String name(int callState) {
        return CallStates.name(callState);
    }

    static int state() {
        return state;
    }

    /**
     * Asks for the permission once, at the first start where it is not granted: a no is
     * remembered here, and the user can still grant it later in Android's settings (start
     * checks the grant each time).
     */
    static void ask(Activity a) {
        if (granted(a)) return;
        android.content.SharedPreferences prefs = a.getSharedPreferences("panel", Context.MODE_PRIVATE);
        if (prefs.getBoolean(ASKED, false)) return;
        prefs.edit().putBoolean(ASKED, true).apply();
        a.requestPermissions(new String[] {Manifest.permission.READ_PHONE_STATE}, REQUEST);
    }

    static boolean granted(Context c) {
        return c.checkSelfPermission(Manifest.permission.READ_PHONE_STATE)
                == PackageManager.PERMISSION_GRANTED;
    }

    /** Call states from now on, where the permission is granted. */
    static synchronized void start(Context c) {
        if (listener != null || !granted(c)) return;
        Context app = c.getApplicationContext();
        TelephonyManager tm = app.getSystemService(TelephonyManager.class);
        if (tm == null) return;
        state = tm.getCallState();
        if (Build.VERSION.SDK_INT >= 31) {
            Object cb = Api31.listen(tm, app);
            if (cb == null) return;
            listener = cb;
            callback = true;
        } else {
            // The Looper constructor is gone from recent SDKs; this one listens on the thread
            // that calls listen(), which is the main thread here.
            PhoneStateListener l = new PhoneStateListener() {
                @Override
                public void onCallStateChanged(int callState, String number) {
                    note(callState);  // the number is never kept, printed or passed on
                }
            };
            tm.listen(l, PhoneStateListener.LISTEN_CALL_STATE);
            listener = l;
            callback = false;
        }
        telephony = tm;
        where = app;
        // ikernel knows the state from now, not only from the next change.
        BatteryLink.post(app, CallStates.record(state));
    }

    /** No more call states: what a call does from now on is Android's business alone. */
    static synchronized void stop(Context c) {
        TelephonyManager tm = telephony;
        Object l = listener;
        boolean wasCallback = callback;
        telephony = null;
        listener = null;
        callback = false;
        where = null;
        if (tm == null || l == null) return;
        if (wasCallback) Api31.stop(tm, l);
        else tm.listen((PhoneStateListener) l, PhoneStateListener.LISTEN_NONE);
    }

    private static void note(int callState) {
        if (callState == state) return;
        state = callState;
        Log.i(TAG, "call " + name(callState));
        Context to = where;
        if (to != null) BatteryLink.post(to, CallStates.record(callState));  // to the guest's ikernel
    }

    /**
     * TelephonyCallback exists from Android 12. An older phone never loads this class, so the
     * three call states are read there through PhoneStateListener instead.
     */
    private static final class Api31 {
        static Object listen(TelephonyManager tm, Context app) {
            TelephonyCallback cb = new Callback();
            try {
                tm.registerTelephonyCallback(app.getMainExecutor(), cb);
            } catch (RuntimeException e) {  // no telephony on this device: nothing to watch
                Log.i(TAG, "call states unavailable: " + e.getClass().getSimpleName());
                return null;
            }
            return cb;
        }

        static void stop(TelephonyManager tm, Object cb) {
            tm.unregisterTelephonyCallback((TelephonyCallback) cb);
        }

        static final class Callback extends TelephonyCallback
                implements TelephonyCallback.CallStateListener {
            @Override
            public void onCallStateChanged(int callState) {
                note(callState);
            }
        }
    }
}
