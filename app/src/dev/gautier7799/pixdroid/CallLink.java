// SPDX-License-Identifier: GPL-3.0-or-later

package dev.gautier7799.pixdroid;

import android.Manifest;
import android.app.Activity;
import android.content.Context;
import android.content.SharedPreferences;
import android.content.pm.PackageManager;
import android.util.Log;

import org.json.JSONObject;

import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;

/**
 * Calls between the guest and the phone, both ways: the guest asks for a call to be placed,
 * answered or ended (IDTL_MSG_CALL_DIAL/ANSWER/END), and the phone tells it what the radio is
 * doing (IDTL_MSG_CALL_STATE). Android places the call and carries its audio; nothing here makes
 * a call on the guest's side, and nothing here draws one.
 */
final class CallLink {
    /** What the phone is doing, for whatever draws it: the sheet in PixeliDroid, and the guest. */
    interface Listener {
        void onCallState(String state, String number, boolean incoming);
    }

    /**
     * The permissions a call needs, each for a different reason: CALL_PHONE places one,
     * ANSWER_PHONE_CALLS answers and ends one, and READ_PHONE_STATE is what makes the radio report
     * the calls at all - without it PhoneStateListener is silent, so an incoming call never reaches
     * the screen it was meant for.
     */
    private static final String[] NEEDED = {
            Manifest.permission.CALL_PHONE,
            Manifest.permission.ANSWER_PHONE_CALLS,
            Manifest.permission.READ_PHONE_STATE,
    };

    private static final String TAG = "PixdroidCall";
    static final int REQUEST = 45;
    private static final String ASKED = "call_asked";

    static final String STATE_IDLE = "idle";

    private static Context context;
    private static volatile Listener listener;
    private static volatile String lastState = "";
    private static volatile String lastNumber = "";
    private static volatile boolean lastIncoming;

    private CallLink() {
    }

    /** What the phone is doing now, as the last state told to the guest and the sheet. */
    static String lastState() {
        return lastState;
    }

    static boolean granted(Context c) {
        return c.checkSelfPermission(Manifest.permission.CALL_PHONE) == PackageManager.PERMISSION_GRANTED;
    }

    /** Whether the radio will report calls to this app at all. */
    static boolean listening(Context c) {
        return c.checkSelfPermission(Manifest.permission.READ_PHONE_STATE) == PackageManager.PERMISSION_GRANTED;
    }

    /** Whether the system will still show the dialog, or the answer is "no" for good. */
    static boolean canAsk(Activity a) {
        for (String permission : NEEDED) {
            if (a.checkSelfPermission(permission) == PackageManager.PERMISSION_GRANTED) continue;
            if (a.shouldShowRequestPermissionRationale(permission)) return true;
        }
        // Never asked yet: the dialog is still coming.
        return !a.getSharedPreferences("panel", Context.MODE_PRIVATE).getBoolean(ASKED, false);
    }

    /** Asks for what a call needs, once, and only for what is still missing. */
    static void ask(Activity a) {
        List<String> missing = new ArrayList<>();
        for (String permission : NEEDED) {
            if (a.checkSelfPermission(permission) != PackageManager.PERMISSION_GRANTED) missing.add(permission);
        }
        if (missing.isEmpty()) return;
        SharedPreferences prefs = a.getSharedPreferences("panel", Context.MODE_PRIVATE);
        boolean settled = prefs.getBoolean(ASKED, false)
                && !a.shouldShowRequestPermissionRationale(missing.get(0));
        if (settled) return;
        prefs.edit().putBoolean(ASKED, true).apply();
        a.requestPermissions(missing.toArray(new String[0]), REQUEST);
    }

    /** Points the call state at what draws it, and says where the phone already is. */
    static void setListener(Listener l) {
        listener = l;
        String state = lastState;
        if (l != null && !state.isEmpty() && !STATE_IDLE.equals(state)) {
            l.onCallState(state, lastNumber, lastIncoming);
        }
    }

    static void start(Context c) {
        context = c.getApplicationContext();
        TelephonyLink.registerHandler(TelephonyLink.DOMAIN_CALL, new TelephonyLink.FrameHandler() {
            @Override public void onFrame(int type, int flags, byte[] payload) {
                if (payload == null || payload.length == 0) return;
                take(type, new String(payload, StandardCharsets.UTF_8));
            }

            /**
             * A guest that has just connected knows nothing of a call already up - it missed the
             * state that said so. What was last reported is sent again, and nothing when the
             * phone is idle: a state repeated into a call that has ended would be a call the
             * guest draws and cannot end.
             */
            @Override public void onGuestConnected() {
                String state = lastState;
                if (state.isEmpty() || STATE_IDLE.equals(state)) return;
                sendState(state, lastNumber, lastIncoming);
            }
        });
        CallEvents.start(c, new CallEvents.Sink() {
            @Override public void onCallEvent(String event, String number) {
                Log.i(TAG, "call " + event + (number == null || number.isEmpty() ? "" : " " + number));
                report(event, number);
            }
        });
    }

    static void stop() {
        if (context != null) CallEvents.stop(context);
        TelephonyLink.registerHandler(TelephonyLink.DOMAIN_CALL, null);
        context = null;
    }

    /** A frame from the guest, on the socket reader thread: the request, and its answer. */
    private static void take(int type, String text) {
        Context c = context;
        if (c == null) return;
        String uuid;
        String number;
        try {
            JSONObject json = new JSONObject(text);
            uuid = json.optString("uuid", "");
            number = json.optString("number", "");
        } catch (Exception notJson) {
            Log.w(TAG, "call frame that is not JSON: " + text);
            return;
        }
        if (type == TelephonyLink.MSG_CALL_DIAL) {
            String refusal = CallControl.dial(c, number);
            result(uuid, refusal.isEmpty(), refusal);
        } else if (type == TelephonyLink.MSG_CALL_ANSWER) {
            boolean asked = CallControl.answer(c);
            result(uuid, asked, asked ? "" : CallControl.REFUSED_STATE);
        } else if (type == TelephonyLink.MSG_CALL_END) {
            boolean asked = CallControl.hangUp(c);
            result(uuid, asked, asked ? "" : CallControl.REFUSED_STATE);
        }
    }

    private static void result(String uuid, boolean ok, String reason) {
        try {
            JSONObject json = new JSONObject();
            json.put("uuid", uuid);
            json.put("ok", ok);
            json.put("reason", reason);
            TelephonyLink.sendJson(TelephonyLink.MSG_CALL_RESULT, json);
        } catch (Exception e) {
            Log.w(TAG, "call result not sent: " + e);
        }
    }

    /** The event CallEvents reported, as the state the guest is told. */
    static String state(String event) {
        if (CallEvents.INCOMING.equals(event)) return "ringing";
        if (CallEvents.OUTGOING.equals(event)) return "offhook";
        if (CallEvents.ANSWERED.equals(event)) return "answered";
        if (CallEvents.DISCONNECTED.equals(event)) return STATE_IDLE;
        return "";
    }

    private static void report(String event, String number) {
        String state = state(event);
        if (state.isEmpty()) return;
        sendState(state, number == null ? "" : number, CallEvents.INCOMING.equals(event));
    }

    /** What the phone is doing, kept for a guest that connects later and sent to the one here. */
    private static void sendState(String state, String number, boolean incoming) {
        lastState = state;
        lastNumber = number;
        lastIncoming = incoming;
        Listener l = listener;
        if (l != null) {
            try {
                l.onCallState(state, number, incoming);
            } catch (RuntimeException e) {
                Log.w(TAG, "call listener threw: " + e);
            }
        }
        try {
            JSONObject json = new JSONObject();
            json.put("state", state);
            json.put("number", number);
            json.put("incoming", incoming);
            TelephonyLink.sendJson(TelephonyLink.MSG_CALL_STATE, json);
        } catch (Exception e) {
            Log.w(TAG, "call state not sent: " + e);
        }
    }
}
