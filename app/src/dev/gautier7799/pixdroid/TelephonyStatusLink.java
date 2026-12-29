// SPDX-License-Identifier: GPL-3.0-or-later

package dev.gautier7799.pixdroid;

import android.Manifest;
import android.app.Activity;
import android.content.Context;
import android.content.SharedPreferences;
import android.content.pm.PackageManager;
import android.os.Build;
import android.os.SystemClock;
import android.provider.Settings;
import android.telephony.CellSignalStrength;
import android.telephony.PhoneStateListener;
import android.telephony.ServiceState;
import android.telephony.SignalStrength;
import android.telephony.SubscriptionInfo;
import android.telephony.SubscriptionManager;
import android.telephony.TelephonyCallback;
import android.telephony.TelephonyManager;
import android.util.Log;

import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicBoolean;

/**
 * The phone's own telephony, as the guest reads it: Android's {@link TelephonyManager} is the
 * source, and what it reports becomes {@code telephony-v1} beside the root (see
 * {@link TelephonyStatus}), which the guest's daemons read the way {@code network-v4} is read.
 *
 * It only reports. Nothing here dials, answers, sends, or reads a phone number, a subscriber id,
 * a device id or a contact: the SIM's state, the network's name and type, the signal's strength
 * and whether the phone is roaming are what the file carries, and a value Android does not give
 * is written as unknown.
 */
final class TelephonyStatusLink {
    private static final String TAG = "Pixdroid";
    static final int REQUEST = 43;                          // Activity.requestPermissions' code
    private static final String ASKED = "telephony-asked";  // the "panel" preferences' key
    private static final long SIGNAL_INTERVAL_MS = 2000;    // the strength changes far more often than a file is worth

    private static TelephonyManager telephony;
    private static SubscriptionManager subscriptions;
    private static Object listener;   // a TelephonyCallback (Android 12 and on) or a PhoneStateListener
    private static SubscriptionManager.OnSubscriptionsChangedListener subscriptionsListener;
    private static Context context;
    private static File file;
    private static long lastSignal;
    private static ServiceState serviceState;
    private static SignalStrength signal;

    private static final AtomicBoolean writing = new AtomicBoolean();
    private static final ExecutorService WRITER = Executors.newSingleThreadExecutor(runnable -> {
        Thread thread = new Thread(runnable, "telephony-link");
        thread.setDaemon(true);
        return thread;
    });

    private TelephonyStatusLink() {}

    /** Asks for the permission once, at the first start where it is not granted. */
    static void ask(Activity a) {
        if (granted(a)) return;
        SharedPreferences prefs = a.getSharedPreferences("panel", Context.MODE_PRIVATE);
        if (prefs.getBoolean(ASKED, false)) return;
        prefs.edit().putBoolean(ASKED, true).apply();
        a.requestPermissions(new String[] {Manifest.permission.READ_PHONE_STATE}, REQUEST);
    }

    static boolean granted(Context c) {
        return c.checkSelfPermission(Manifest.permission.READ_PHONE_STATE)
                == PackageManager.PERMISSION_GRANTED;
    }

    /** Starts reporting while Pixdroid is in front; a later call once the permission is granted retries. */
    static synchronized void start(Context c) {
        if (!granted(c)) return;
        context = c.getApplicationContext();
        file = new File(Kernel.home(context), TelephonyStatus.NAME);
        if (telephony != null) {
            schedule();
            return;
        }
        TelephonyManager manager = context.getSystemService(TelephonyManager.class);
        if (manager == null) return;
        subscriptions = context.getSystemService(SubscriptionManager.class);
        try {
            listener = Build.VERSION.SDK_INT >= 31 ? Api31.listen(manager, context) : Legacy.listen(manager);
        } catch (RuntimeException e) {
            Log.w(TAG, "Cannot watch the phone's telephony", e);
            return;
        }
        telephony = manager;
        if (subscriptions != null) {
            subscriptionsListener = new SubscriptionManager.OnSubscriptionsChangedListener() {
                @Override public void onSubscriptionsChanged() {
                    schedule();
                }
            };
            try {
                subscriptions.addOnSubscriptionsChangedListener(subscriptionsListener);
            } catch (RuntimeException e) {
                Log.w(TAG, "Cannot watch the phone's subscriptions", e);
            }
        }
        schedule();
    }

    /** Stops reporting: a call that arrives while Pixdroid is away costs nothing. */
    static synchronized void stop() {
        if (telephony != null && listener != null) {
            try {
                if (Build.VERSION.SDK_INT >= 31) Api31.stop(telephony, listener);
                else Legacy.stop(telephony, listener);
            } catch (RuntimeException ignored) {
                // The service can be gone with the radio; the next start registers again.
            }
        }
        if (subscriptions != null && subscriptionsListener != null) {
            try {
                subscriptions.removeOnSubscriptionsChangedListener(subscriptionsListener);
            } catch (RuntimeException ignored) {
                // As above.
            }
        }
        telephony = null;
        subscriptions = null;
        listener = null;
        subscriptionsListener = null;
        serviceState = null;
        signal = null;
        context = null;
        file = null;
    }

    static void onServiceState(ServiceState state) {
        serviceState = state;
        schedule();
    }

    static void onSignalStrength(SignalStrength strength) {
        signal = strength;
        long now = SystemClock.elapsedRealtime();
        if (now - lastSignal < SIGNAL_INTERVAL_MS) return;
        lastSignal = now;
        schedule();
    }

    static void onDataConnection() {
        schedule();
    }

    /** One write at a time, always of the current state: a change during a write is not lost. */
    private static void schedule() {
        if (!writing.compareAndSet(false, true)) return;
        WRITER.execute(() -> {
            try {
                publish();
            } catch (RuntimeException e) {
                Log.w(TAG, "Cannot publish " + TelephonyStatus.NAME, e);
            } finally {
                writing.set(false);
            }
        });
    }

    private static void publish() {
        Context c = context;
        File target = file;
        TelephonyManager manager = telephony;
        if (c == null || target == null || manager == null) return;
        TelephonyStatus status = snapshot(c, manager);
        File tmp = new File(target.getParentFile(), TelephonyStatus.NAME + ".tmp");
        try {
            try (FileOutputStream out = new FileOutputStream(tmp)) {
                out.write(status.encode().getBytes(StandardCharsets.UTF_8));
            }
            if (!tmp.renameTo(target)) throw new IOException("cannot publish " + TelephonyStatus.NAME);
        } catch (IOException e) {
            tmp.delete();
            Log.w(TAG, "Cannot update " + TelephonyStatus.NAME, e);
        }
    }

    /** Android's answers, each one guarded: a permission withdrawn or a radio gone is unknown, not a crash. */
    private static TelephonyStatus snapshot(Context c, TelephonyManager manager) {
        TelephonyStatus status = new TelephonyStatus();
        status.updated = System.currentTimeMillis();
        try {
            status.sim = simStateName(manager.getSimState());
            status.carrier = manager.getSimOperatorName();
            if (status.carrier == null || status.carrier.isEmpty())
                status.carrier = manager.getNetworkOperatorName();
            if (status.carrier == null) status.carrier = "";
            operator(manager.getSimOperator(), status);
            status.data = dataStateName(manager.getDataState());
            status.dataType = typeName(manager.getDataNetworkType());
            status.voiceType = typeName(manager.getVoiceNetworkType());
        } catch (RuntimeException e) {
            Log.w(TAG, "The phone's telephony is not readable", e);
        }
        SubscriptionInfo active = activeSubscription();
        if (active != null) {
            CharSequence name = active.getCarrierName();
            if (name != null && name.length() != 0) status.carrier = name.toString();
            if (active.getMcc() != 0) status.mcc = Integer.toString(active.getMcc());
            if (active.getMnc() != 0) status.mnc = pad(active.getMnc());
        }
        try {
            if (subscriptions != null) {
                List<SubscriptionInfo> all = subscriptions.getActiveSubscriptionInfoList();
                if (all != null && !all.isEmpty()) status.subscriptions = all.size();
            }
        } catch (RuntimeException e) {
            Log.w(TAG, "The phone's subscriptions are not readable", e);
        }
        ServiceState state = serviceState;
        if (state == null) {
            try {
                state = manager.getServiceState();
            } catch (RuntimeException e) {
                Log.w(TAG, "The phone's service state is not readable", e);
            }
        }
        if (state != null) status.roaming = state.getRoaming();
        SignalStrength strength = signal;
        if (strength == null) {
            try {
                strength = manager.getSignalStrength();
            } catch (RuntimeException e) {
                Log.w(TAG, "The phone's signal is not readable", e);
            }
        }
        if (strength != null) {
            int level = strength.getLevel();
            if (level >= 0) status.bars = Math.min(4, level);
            status.dbm = strongestDbm(strength);
        }
        status.airplane = airplane(c);
        return status;
    }

    /** The subscription carrying the phone's data, else the first one a phone with two SIMs has. */
    private static SubscriptionInfo activeSubscription() {
        SubscriptionManager manager = subscriptions;
        if (manager == null) return null;
        try {
            List<SubscriptionInfo> all = manager.getActiveSubscriptionInfoList();
            if (all == null || all.isEmpty()) return null;
            int data = SubscriptionManager.getDefaultDataSubscriptionId();
            for (SubscriptionInfo info : all)
                if (info.getSubscriptionId() == data) return info;
            return all.get(0);
        } catch (RuntimeException e) {
            return null;
        }
    }

    private static int strongestDbm(SignalStrength strength) {
        try {
            List<CellSignalStrength> cells = strength.getCellSignalStrengths();
            if (cells == null) return -1;
            int best = -1;
            for (CellSignalStrength cell : cells) {
                if (cell == null) continue;
                int dbm = cell.getDbm();
                if (dbm < 0 && dbm > -200 && (best == -1 || dbm > best)) best = dbm;
            }
            return best;
        } catch (RuntimeException e) {
            return -1;
        }
    }

    // A subscription's integer drops the leading zero of a 2-digit MNC.
    private static String pad(int mnc) {
        String value = Integer.toString(mnc);
        return value.length() < 2 ? "0" + value : value;
    }

    private static void operator(String numeric, TelephonyStatus status) {
        if (numeric == null || numeric.length() < 5) return;
        status.mcc = numeric.substring(0, 3);
        status.mnc = numeric.substring(3);
    }

    private static boolean airplane(Context c) {
        try {
            return Settings.Global.getInt(c.getContentResolver(), Settings.Global.AIRPLANE_MODE_ON, 0) != 0;
        } catch (RuntimeException e) {
            return false;
        }
    }

    private static String simStateName(int state) {
        switch (state) {
            case TelephonyManager.SIM_STATE_ABSENT: return "absent";
            case TelephonyManager.SIM_STATE_PIN_REQUIRED: return "pin_required";
            case TelephonyManager.SIM_STATE_PUK_REQUIRED: return "puk_required";
            case TelephonyManager.SIM_STATE_NETWORK_LOCKED: return "network_locked";
            case TelephonyManager.SIM_STATE_READY: return "ready";
            case TelephonyManager.SIM_STATE_NOT_READY: return "not_ready";
            case TelephonyManager.SIM_STATE_PERM_DISABLED: return "permanently_disabled";
            case TelephonyManager.SIM_STATE_CARD_IO_ERROR: return "card_io_error";
            case TelephonyManager.SIM_STATE_CARD_RESTRICTED: return "card_restricted";
            default: return TelephonyStatus.UNKNOWN;
        }
    }

    private static String dataStateName(int state) {
        switch (state) {
            case TelephonyManager.DATA_CONNECTED: return "connected";
            case TelephonyManager.DATA_CONNECTING: return "connecting";
            case TelephonyManager.DATA_SUSPENDED: return "suspended";
            case TelephonyManager.DATA_DISCONNECTED: return "disconnected";
            case TelephonyManager.DATA_DISCONNECTING: return "disconnecting";
            case TelephonyManager.DATA_HANDOVER_IN_PROGRESS: return "handover";
            default: return TelephonyStatus.UNKNOWN;
        }
    }

    private static String typeName(int type) {
        switch (type) {
            case TelephonyManager.NETWORK_TYPE_GPRS: return "GPRS";
            case TelephonyManager.NETWORK_TYPE_EDGE: return "EDGE";
            case TelephonyManager.NETWORK_TYPE_UMTS: return "UMTS";
            case TelephonyManager.NETWORK_TYPE_CDMA: return "CDMA";
            case TelephonyManager.NETWORK_TYPE_EVDO_0: return "EVDO_0";
            case TelephonyManager.NETWORK_TYPE_EVDO_A: return "EVDO_A";
            case TelephonyManager.NETWORK_TYPE_1xRTT: return "1xRTT";
            case TelephonyManager.NETWORK_TYPE_HSDPA: return "HSDPA";
            case TelephonyManager.NETWORK_TYPE_HSUPA: return "HSUPA";
            case TelephonyManager.NETWORK_TYPE_HSPA: return "HSPA";
            case TelephonyManager.NETWORK_TYPE_IDEN: return "iDEN";
            case TelephonyManager.NETWORK_TYPE_EVDO_B: return "EVDO_B";
            case TelephonyManager.NETWORK_TYPE_LTE: return "LTE";
            case TelephonyManager.NETWORK_TYPE_EHRPD: return "eHRPD";
            case TelephonyManager.NETWORK_TYPE_HSPAP: return "HSPA+";
            case TelephonyManager.NETWORK_TYPE_GSM: return "GSM";
            case TelephonyManager.NETWORK_TYPE_TD_SCDMA: return "TD-SCDMA";
            case TelephonyManager.NETWORK_TYPE_IWLAN: return "IWLAN";
            case TelephonyManager.NETWORK_TYPE_NR: return "NR";
            default: return TelephonyStatus.UNKNOWN;
        }
    }

    /** Android 12 and on: the callback the platform recommends, with the main thread as its executor. */
    private static final class Api31 {
        private Api31() {}

        static Object listen(TelephonyManager manager, Context c) {
            Callback callback = new Callback();
            manager.registerTelephonyCallback(c.getMainExecutor(), callback);
            return callback;
        }

        static void stop(TelephonyManager manager, Object listener) {
            manager.unregisterTelephonyCallback((TelephonyCallback) listener);
        }

        private static final class Callback extends TelephonyCallback
                implements TelephonyCallback.ServiceStateListener,
                           TelephonyCallback.SignalStrengthsListener,
                           TelephonyCallback.DataConnectionStateListener {
            @Override public void onServiceStateChanged(ServiceState state) {
                TelephonyStatusLink.onServiceState(state);
            }

            @Override public void onSignalStrengthsChanged(SignalStrength strength) {
                TelephonyStatusLink.onSignalStrength(strength);
            }

            @Override public void onDataConnectionStateChanged(int state, int networkType) {
                TelephonyStatusLink.onDataConnection();
            }
        }
    }

    /** Before Android 12: the listener it replaced, which reports the same three things. */
    private static final class Legacy {
        private Legacy() {}

        static Object listen(TelephonyManager manager) {
            PhoneStateListener listener = new PhoneStateListener() {
                @Override public void onServiceStateChanged(ServiceState state) {
                    TelephonyStatusLink.onServiceState(state);
                }

                @Override public void onSignalStrengthsChanged(SignalStrength strength) {
                    TelephonyStatusLink.onSignalStrength(strength);
                }

                @Override public void onDataConnectionStateChanged(int state, int networkType) {
                    TelephonyStatusLink.onDataConnection();
                }
            };
            manager.listen(listener, PhoneStateListener.LISTEN_SERVICE_STATE
                    | PhoneStateListener.LISTEN_SIGNAL_STRENGTHS
                    | PhoneStateListener.LISTEN_DATA_CONNECTION_STATE);
            return listener;
        }

        static void stop(TelephonyManager manager, Object listener) {
            manager.listen((PhoneStateListener) listener, PhoneStateListener.LISTEN_NONE);
        }
    }
}
