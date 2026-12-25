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

/**
 * Calls between the guest and the phone, both ways: the guest asks for a call to be placed,
 * answered or ended (IDTL_MSG_CALL_DIAL/ANSWER/END), and the phone tells it what the radio is
 * doing (IDTL_MSG_CALL_STATE). Android places the call and carries its audio; nothing here makes
 * a call on the guest's side, and nothing here draws one.
 */
final class CallLink {
    private static final String TAG = "PixdroidCall";
    static final int REQUEST = 45;
    private static final String ASKED = "call_asked";

    private static Context context;

    private CallLink() {
    }

    static boolean granted(Context c) {
        return c.checkSelfPermission(Manifest.permission.CALL_PHONE) == PackageManager.PERMISSION_GRANTED;
    }

    /** Asks for CALL_PHONE, once the system still explains a refusal. */
    static void ask(Activity a) {
        if (granted(a)) return;
        SharedPreferences prefs = a.getSharedPreferences("panel", Context.MODE_PRIVATE);
        boolean settled = prefs.getBoolean(ASKED, false)
                && !a.shouldShowRequestPermissionRationale(Manifest.permission.CALL_PHONE);
        if (settled) return;
        prefs.edit().putBoolean(ASKED, true).apply();
        a.requestPermissions(new String[] {Manifest.permission.CALL_PHONE}, REQUEST);
    }

    static void start(Context c) {
        context = c.getApplicationContext();
        TelephonyLink.registerHandler(TelephonyLink.DOMAIN_CALL, new TelephonyLink.FrameHandler() {
            @Override public void onFrame(int type, int flags, byte[] payload) {
                if (payload == null || payload.length == 0) return;
                take(type, new String(payload, StandardCharsets.UTF_8));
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
        if (CallEvents.DISCONNECTED.equals(event)) return "idle";
        return "";
    }

    private static void report(String event, String number) {
        String state = state(event);
        if (state.isEmpty()) return;
        try {
            JSONObject json = new JSONObject();
            json.put("state", state);
            json.put("number", number == null ? "" : number);
            json.put("incoming", CallEvents.INCOMING.equals(event));
            TelephonyLink.sendJson(TelephonyLink.MSG_CALL_STATE, json);
        } catch (Exception e) {
            Log.w(TAG, "call state not sent: " + e);
        }
    }
}
