// SPDX-License-Identifier: GPL-3.0-or-later

package dev.gautier7799.pixdroid.host;

import android.app.Service;
import android.content.Intent;
import android.os.Binder;
import android.os.Bundle;
import android.os.Handler;
import android.os.IBinder;
import android.os.Looper;
import android.os.Message;
import android.os.Messenger;
import android.os.RemoteException;
import android.util.Log;
import android.view.Surface;

import java.util.Arrays;
import java.util.HashSet;
import java.util.Set;

import dev.gautier7799.pixdroid.HostBridge;

/**
 * The guest's picture, for a launcher that hosts it: a bound service that puts the running
 * panel on a surface the caller owns, and carries the caller's touches into iOS.
 *
 * <p>Only the packages below may bind; they hold this app's {@code HOST_GUEST} permission,
 * which the manifest declares at install. A caller that is not one of them gets no binder.
 *
 * <p>The protocol is {@link Message}-based so that both ends carry it without generated code:
 * the caller sends a message with a {@code replyTo} messenger and the service answers there.
 */
public class IosHostService extends Service {

    /** The action a host binds by; its package must be one of {@link #ALLOWED_PACKAGES}. */
    public static final String ACTION = "dev.gautier7799.pixdroid.action.IOS_GUEST_HOST";

    /** A host asks what the guest is doing; {@code replyTo} gets {@link #MSG_STATE}. */
    public static final int MSG_QUERY = 1;
    /** A host hands over the surface to show the picture on: surface, width, height. */
    public static final int MSG_ATTACH = 2;
    /** A host is done with the surface. */
    public static final int MSG_DETACH = 3;
    /** One finger of a touch, at u, v in [0..1] of the picture: phase, finger, u, v, time. */
    public static final int MSG_TOUCH = 4;

    /** The answer to {@link #MSG_QUERY} and {@link #MSG_ATTACH}. */
    public static final int MSG_STATE = 101;
    /** What went wrong: {@code message}. */
    public static final int MSG_ERROR = 102;

    public static final String KEY_READY = "ready";
    public static final String KEY_ATTACHED = "attached";
    public static final String KEY_FRAME_WIDTH = "frameWidth";
    public static final String KEY_FRAME_HEIGHT = "frameHeight";
    public static final String KEY_LEFT = "left";
    public static final String KEY_TOP = "top";
    public static final String KEY_PANEL_WIDTH = "panelWidth";
    public static final String KEY_PANEL_HEIGHT = "panelHeight";
    public static final String KEY_SURFACE = "surface";
    public static final String KEY_WIDTH = "width";
    public static final String KEY_HEIGHT = "height";
    public static final String KEY_PHASE = "phase";
    public static final String KEY_FINGER = "finger";
    public static final String KEY_U = "u";
    public static final String KEY_V = "v";
    public static final String KEY_TIME = "time";
    public static final String KEY_MESSAGE = "message";

    private static final String TAG = "IosHostService";

    /** Launchers of this fork and of its debug, nightly and Play builds. */
    private static final Set<String> ALLOWED_PACKAGES = new HashSet<>(Arrays.asList(
            "app.lawnchair",
            "app.lawnchair.debug",
            "app.lawnchair.nightly",
            "app.lawnchair.play"));

    private final Handler handler = new Handler(Looper.getMainLooper(), this::onMessage);
    private final Messenger messenger = new Messenger(handler);
    private final int[] rect = new int[4];
    private boolean attached;

    @Override
    public IBinder onBind(Intent intent) {
        if (!callerAllowed()) {
            Log.w(TAG, "bind refused: caller " + Binder.getCallingUid() + " is not a host");
            return null;
        }
        return messenger.getBinder();
    }

    @Override
    public boolean onUnbind(Intent intent) {
        detach();
        return false;
    }

    @Override
    public void onDestroy() {
        detach();
        super.onDestroy();
    }

    private boolean callerAllowed() {
        int uid = Binder.getCallingUid();
        if (uid == android.os.Process.myUid()) {
            return true;
        }
        String[] packages = getPackageManager().getPackagesForUid(uid);
        if (packages == null) {
            return false;
        }
        for (String name : packages) {
            if (ALLOWED_PACKAGES.contains(name)) {
                return true;
            }
        }
        return false;
    }

    private boolean onMessage(Message message) {
        Messenger reply = message.replyTo;
        switch (message.what) {
            case MSG_QUERY:
                answer(reply, false, null);
                return true;
            case MSG_ATTACH:
                attach(message.getData(), reply);
                return true;
            case MSG_DETACH:
                detach();
                answer(reply, false, null);
                return true;
            case MSG_TOUCH:
                touch(message.getData());
                return true;
            default:
                return false;
        }
    }

    private void attach(Bundle data, Messenger reply) {
        Surface surface = data == null ? null : data.getParcelable(KEY_SURFACE);
        int width = data == null ? 0 : data.getInt(KEY_WIDTH);
        int height = data == null ? 0 : data.getInt(KEY_HEIGHT);
        if (!HostBridge.ready()) {
            answer(reply, false, "guest is not running");
            return;
        }
        int[] placed = HostBridge.attach(surface, width, height);
        if (placed == null) {
            answer(reply, false, "no usable surface");
            return;
        }
        System.arraycopy(placed, 0, rect, 0, rect.length);
        attached = true;
        answer(reply, true, null);
        Log.i(TAG, "picture attached at " + rect[0] + "," + rect[1]
                + " " + rect[2] + "x" + rect[3]);
    }

    private void detach() {
        if (!attached) {
            return;
        }
        attached = false;
        HostBridge.detach();
        Log.i(TAG, "picture detached");
    }

    private void touch(Bundle data) {
        if (!attached || data == null) {
            return;
        }
        HostBridge.touch(
                data.getInt(KEY_PHASE),
                data.getInt(KEY_FINGER),
                data.getFloat(KEY_U),
                data.getFloat(KEY_V),
                data.getLong(KEY_TIME, System.nanoTime()));
    }

    private void answer(Messenger reply, boolean attachedNow, String error) {
        if (reply == null) {
            return;
        }
        Bundle state = new Bundle();
        state.putBoolean(KEY_READY, HostBridge.ready());
        state.putBoolean(KEY_ATTACHED, attached || attachedNow);
        long size = HostBridge.frameSize();
        state.putInt(KEY_FRAME_WIDTH, (int) (size >>> 32));
        state.putInt(KEY_FRAME_HEIGHT, (int) (size & 0xffffffffL));
        state.putInt(KEY_LEFT, rect[0]);
        state.putInt(KEY_TOP, rect[1]);
        state.putInt(KEY_PANEL_WIDTH, rect[2]);
        state.putInt(KEY_PANEL_HEIGHT, rect[3]);
        if (error != null) {
            state.putString(KEY_MESSAGE, error);
        }
        try {
            Message out = Message.obtain(null, error == null ? MSG_STATE : MSG_ERROR);
            out.setData(state);
            reply.send(out);
        } catch (RemoteException e) {
            Log.w(TAG, "the host is gone", e);
        }
    }
}
