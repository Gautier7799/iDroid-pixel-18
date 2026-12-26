// SPDX-License-Identifier: GPL-3.0-or-later

package dev.gautier7799.pixdroid;

import android.Manifest;
import android.app.Activity;
import android.app.PendingIntent;
import android.content.BroadcastReceiver;
import android.content.ContentResolver;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.content.SharedPreferences;
import android.content.pm.PackageManager;
import android.database.ContentObserver;
import android.database.Cursor;
import android.net.Uri;
import android.os.Build;
import android.os.Handler;
import android.os.Looper;
import android.provider.Telephony;
import android.telephony.SmsManager;
import android.telephony.SubscriptionManager;
import android.util.Log;

import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.Executors;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;

/**
 * Text messages between the phone and the guest: Android's own SMS store is the source for what
 * arrived, and Android's own {@link SmsManager} sends what the guest asks for. Each message is a
 * file of its own (see {@link SmsRecord}) under {@code sms-in/} and {@code sms-sent/}, written
 * whole and renamed into place, so neither side reads half of one.
 *
 * The guest writes a request into {@code sms-out/}; this sends it, answers in {@code sms-sent/}
 * with the same name and removes the request. Nothing here keeps a copy of a body, and no body or
 * number is ever logged: the files are the app's private storage, and the guest's daemon removes
 * them once it has read them.
 */
final class SmsLink {
    private static final String TAG = "Pixdroid";
    static final int REQUEST = 44;                    // Activity.requestPermissions' code
    private static final String ASKED = "sms-asked";  // the "panel" preferences' key
    private static final String LAST_ID = "sms-last-id";
    private static final long POLL_MS = 2000;
    private static final int MAX_READ = 50;           // one poll's worth, so a full inbox is not a burst

    // What the network says about a message handed over: the radio's own answer, not this
    // app's hope. {@code SENT} is the network's acknowledgement, {@code DELIVERED} the
    // recipient's handset's.
    private static final String SENT_ACTION = "dev.gautier7799.pixdroid.action.SMS_SENT";
    private static final String DELIVERED_ACTION = "dev.gautier7799.pixdroid.action.SMS_DELIVERED";
    private static final String EXTRA_NAME = "name";
    private static final String EXTRA_PART = "part";
    private static final String TAKEN = ".taken";
    private static final String TEMP = ".tmp";

    private static Context context;
    private static ContentObserver observer;
    private static ScheduledExecutorService worker;
    private static BroadcastReceiver results;
    private static BroadcastReceiver arrivals;
    private static boolean running;
    private static boolean attached;

    private SmsLink() {}

    static void ask(Activity a) {
        if (granted(a)) return;
        SharedPreferences prefs = a.getSharedPreferences("panel", Context.MODE_PRIVATE);
        // Asked before, and refused for good: Android stops showing the dialog, so a second
        // ask is silence. A refusal the system still explains is asked again.
        boolean settled = prefs.getBoolean(ASKED, false)
                && !a.shouldShowRequestPermissionRationale(Manifest.permission.SEND_SMS);
        if (settled) return;
        prefs.edit().putBoolean(ASKED, true).apply();
        a.requestPermissions(new String[] {Manifest.permission.SEND_SMS, Manifest.permission.READ_SMS,
                Manifest.permission.RECEIVE_SMS}, REQUEST);
    }

    /** The result of {@link #ask}: a grant clears the mark, so a later denial can ask again. */
    static void permissionResult(Activity a, int[] results) {
        boolean granted = results != null && results.length > 0;
        for (int i = 0; granted && i < results.length; ++i)
            granted = results[i] == PackageManager.PERMISSION_GRANTED;
        if (granted) a.getSharedPreferences("panel", Context.MODE_PRIVATE).edit()
                .remove(ASKED).apply();
    }

    static boolean granted(Context c) {
        return c.checkSelfPermission(Manifest.permission.SEND_SMS) == PackageManager.PERMISSION_GRANTED
                && c.checkSelfPermission(Manifest.permission.READ_SMS) == PackageManager.PERMISSION_GRANTED;
    }

    /** Whether the phone may hand a message over as it arrives, instead of at the next poll. */
    private static boolean canReceive(Context c) {
        return c.checkSelfPermission(Manifest.permission.RECEIVE_SMS) == PackageManager.PERMISSION_GRANTED;
    }

    static synchronized void start(Context c) {
        if (!granted(c)) return;
        context = c.getApplicationContext();
        if (running) {
            // A grant that arrived after the link started still brings messages as they are.
            if (arrivals == null && canReceive(context)) registerArrivals(context);
            readInbox();
            return;
        }
        dir(context, SmsRecord.INBOX).mkdirs();
        dir(context, SmsRecord.OUTBOX).mkdirs();
        dir(context, SmsRecord.SENT).mkdirs();
        worker = Executors.newSingleThreadScheduledExecutor(runnable -> {
            Thread thread = new Thread(runnable, "sms-link");
            thread.setDaemon(true);
            return thread;
        });
        observer = new ContentObserver(new Handler(Looper.getMainLooper())) {
            @Override public void onChange(boolean selfChange, Uri uri) {
                readInbox();
            }
        };
        try {
            context.getContentResolver().registerContentObserver(
                    Telephony.Sms.Inbox.CONTENT_URI, true, observer);
        } catch (RuntimeException e) {
            Log.w(TAG, "Cannot watch the phone's messages", e);
        }
        running = true;
        receivers(context, true);
        readInbox();
        worker.scheduleWithFixedDelay(SmsLink::sendRequests, 0, POLL_MS, TimeUnit.MILLISECONDS);
    }

    /**
     * The radio's answers and, when the phone allows it, a message as it arrives. Both are the
     * app's own broadcasts: a message's file name travels with the send, never its body.
     */
    private static void receivers(Context c, boolean register) {
        if (register) {
            results = new BroadcastReceiver() {
                @Override public void onReceive(Context ctx, Intent intent) {
                    if (intent == null) return;
                    boolean delivered = DELIVERED_ACTION.equals(intent.getAction());
                    answer(ctx, intent.getStringExtra(EXTRA_NAME), delivered, getResultCode());
                }
            };
            IntentFilter filter = new IntentFilter();
            filter.addAction(SENT_ACTION);
            filter.addAction(DELIVERED_ACTION);
            registerReceiver(c, results, filter, true);
            registerArrivals(c);
            return;
        }
        for (BroadcastReceiver receiver : new BroadcastReceiver[] {results, arrivals}) {
            if (receiver == null || c == null) continue;
            try {
                c.unregisterReceiver(receiver);
            } catch (RuntimeException ignored) {
                // Unregistered with the process; nothing to undo.
            }
        }
        results = null;
        arrivals = null;
    }

    private static void registerArrivals(Context c) {
        if (arrivals != null || c == null || !canReceive(c)) return;
        arrivals = new BroadcastReceiver() {
            @Override public void onReceive(Context ctx, Intent intent) {
                readInbox();
            }
        };
        registerReceiver(c, arrivals, new IntentFilter(Telephony.Sms.Intents.SMS_RECEIVED_ACTION), false);
    }

    /**
     * The radio's answer is sent by the phone app through this app's own PendingIntent, so the
     * receiver has to accept a broadcast from another uid (exported). A forged answer can only
     * relabel a message that already exists: {@link #update} ignores a name with no file.
     */
    private static void registerReceiver(Context c, BroadcastReceiver receiver, IntentFilter filter,
                                         boolean exported) {
        if (Build.VERSION.SDK_INT >= 33) {
            c.registerReceiver(receiver, filter,
                    exported ? Context.RECEIVER_EXPORTED : Context.RECEIVER_NOT_EXPORTED);
        } else {
            c.registerReceiver(receiver, filter);
        }
    }

    static synchronized void stop() {
        receivers(context, false);
        if (observer != null && context != null) {
            try {
                context.getContentResolver().unregisterContentObserver(observer);
            } catch (RuntimeException ignored) {
                // The provider can be gone with the process; nothing to unregister then.
            }
        }
        if (worker != null) worker.shutdownNow();
        observer = null;
        worker = null;
        context = null;
        running = false;
    }

    /** Every message the phone received since the last one this app carried. */
    private static void readInbox() {
        ScheduledExecutorService executor = worker;
        Context c = context;
        if (executor == null || c == null) return;
        executor.execute(() -> {
            try {
                collect(c);
            } catch (RuntimeException e) {
                Log.w(TAG, "Cannot read the phone's messages", e);
            }
        });
    }

    private static void collect(Context c) {
        SharedPreferences prefs = c.getSharedPreferences("panel", Context.MODE_PRIVATE);
        long last = prefs.getLong(LAST_ID, 0);
        ContentResolver resolver = c.getContentResolver();
        long highest = last;
        try (Cursor cursor = resolver.query(Telephony.Sms.Inbox.CONTENT_URI,
                new String[] {"_id", "address", "body", "date"},
                "_id > ?", new String[] {Long.toString(last)}, "_id ASC")) {
            if (cursor == null) return;
            for (int i = 0; i < MAX_READ && cursor.moveToNext(); ++i) {
                long id = cursor.getLong(0);
                String address = cursor.getString(1);
                String body = cursor.getString(2);
                long date = cursor.getLong(3);
                if (id > highest) highest = id;
                SmsRecord record = new SmsRecord();
                record.direction = "in";
                record.id = id;
                record.address = address == null ? "" : address;
                record.body = body == null ? "" : body;
                record.timestamp = date;
                record.state = "received";
                record.uuid = "in-" + id;
                write(dir(c, SmsRecord.INBOX),
                        id + "-" + date, record.encode());
            }
        }
        if (highest != last) prefs.edit().putLong(LAST_ID, highest).apply();
    }

    /** What the guest asked to send, one request per file; each answered by name and removed. */
    private static void sendRequests() {
        Context c = context;
        if (c == null) return;
        File outbox = dir(c, SmsRecord.OUTBOX);
        File[] requests = outbox.listFiles();
        if (requests == null) return;
        for (File request : requests) {
            String name = request.getName();
            if (!request.isFile() || name.startsWith(".")) continue;
            SmsRecord record;
            try {
                record = SmsRecord.decode(read(request));
            } catch (IOException e) {
                Log.w(TAG, "Cannot read a message request", e);
                continue;
            }
            if (record == null) {
                request.delete();
                continue;
            }
            record.direction = "out";
            if (record.uuid == null || record.uuid.isEmpty()) record.uuid = name;
            // Answered already: the same request must never be sent twice, whatever restarts.
            if (new File(dir(c, SmsRecord.SENT), name).isFile()) {
                request.delete();
                continue;
            }
            record.state = "pending";
            write(dir(c, SmsRecord.SENT), name, record.encode());
            // Taken before the radio sees it: a crash between the two leaves a record that
            // says "submitted" and no request to send again.
            File taken = new File(outbox, "." + name + TAKEN);
            if (!request.renameTo(taken)) {
                Log.w(TAG, "Cannot take a message request");
                continue;
            }
            record.state = send(c, record, name);
            write(dir(c, SmsRecord.SENT), name, record.encode());
            if (!"submitted".equals(record.state)) taken.delete();
        }
    }

    /**
     * Hands the message to the radio and returns "submitted", or why it did not: the answer
     * arrives later as a broadcast, see {@link #answer}.
     */
    private static String send(Context c, SmsRecord record, String name) {
        if (record.address == null || record.address.isEmpty()) return failed("address");
        if (record.body == null || record.body.isEmpty()) return failed("empty");
        try {
            SmsManager manager = SmsManager.getDefault();
            if (manager == null) return failed("no radio");
            PendingIntent sent = answerIntent(c, SENT_ACTION, name, 0);
            PendingIntent delivered = answerIntent(c, DELIVERED_ACTION, name, 1);
            ArrayList<String> parts = manager.divideMessage(record.body);
            if (parts != null && parts.size() > 1) {
                ArrayList<PendingIntent> sentParts = new ArrayList<>(parts.size());
                ArrayList<PendingIntent> deliveredParts = new ArrayList<>(parts.size());
                for (int i = 0; i < parts.size(); ++i) {
                    sentParts.add(sent);
                    deliveredParts.add(delivered);
                }
                manager.sendMultipartTextMessage(record.address, null, parts, sentParts, deliveredParts);
            } else {
                manager.sendTextMessage(record.address, null, record.body, sent, delivered);
            }
            return "submitted";
        } catch (SecurityException e) {
            return failed("permission");
        } catch (IllegalArgumentException e) {
            return failed("address");
        } catch (RuntimeException e) {
            Log.w(TAG, "The phone could not send a message", e);
            return failed("radio");
        }
    }

    private static PendingIntent answerIntent(Context c, String action, String name, int slot) {
        Intent intent = new Intent(action).setPackage(c.getPackageName()).putExtra(EXTRA_NAME, name);
        return PendingIntent.getBroadcast(c, name.hashCode() * 2 + slot, intent,
                PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);
    }

    /** The radio's answer for one message: whether the network took it, and the handset got it. */
    private static void answer(Context c, String name, boolean delivered, int code) {
        if (name == null || c == null) return;
        if (code == Activity.RESULT_OK) {
            update(c, name, delivered ? "delivered" : "sent", "");
        } else {
            String reason = reasonFor(code);
            update(c, name, failed(reason), reason);
        }
        File taken = new File(dir(c, SmsRecord.OUTBOX), "." + name + TAKEN);
        if (taken.isFile()) taken.delete();
    }

    private static String reasonFor(int code) {
        switch (code) {
            case SmsManager.RESULT_ERROR_NO_SERVICE: return "no service";
            case SmsManager.RESULT_ERROR_RADIO_OFF: return "radio off";
            case SmsManager.RESULT_ERROR_NULL_PDU: return "null pdu";
            case SmsManager.RESULT_ERROR_LIMIT_EXCEEDED: return "limit exceeded";
            case SmsManager.RESULT_ERROR_FDN_CHECK_FAILURE: return "fdn";
            default: return "generic";
        }
    }

    private static String failed(String reason) {
        return "failed: " + reason;
    }

    /** Rewrites one answer's state, keeping its body and its name. */
    private static void update(Context c, String name, String state, String reason) {
        File answer = new File(dir(c, SmsRecord.SENT), name);
        if (!answer.isFile()) return;
        try {
            SmsRecord record = SmsRecord.decode(read(answer));
            if (record == null) return;
            record.state = state;
            record.reason = reason == null ? "" : reason;
            write(dir(c, SmsRecord.SENT), name, record.encode());
        } catch (IOException e) {
            Log.w(TAG, "Cannot update a message's state", e);
        }
    }

    /**
     * What a report may say about this path: permissions, names and counts, never a message,
     * a number or a body.
     */
    static String diagnosticSummary(Context c) {
        StringBuilder s = new StringBuilder();
        s.append("permissions: send=").append(has(c, Manifest.permission.SEND_SMS))
                .append(" read=").append(has(c, Manifest.permission.READ_SMS))
                .append(" receive=").append(has(c, Manifest.permission.RECEIVE_SMS)).append('\n');
        s.append("running=").append(running).append(" last-id=")
                .append(c.getSharedPreferences("panel", Context.MODE_PRIVATE).getLong(LAST_ID, 0))
                .append('\n');
        for (String name : new String[] {SmsRecord.INBOX, SmsRecord.OUTBOX, SmsRecord.SENT})
            s.append(name).append(": ").append(count(dir(c, name))).append('\n');
        return s.toString();
    }

    private static String has(Context c, String permission) {
        return c.checkSelfPermission(permission) == PackageManager.PERMISSION_GRANTED ? "granted" : "denied";
    }

    /** "3 files, 4096 bytes, newest 12 s ago" and nothing about what they hold. */
    private static String count(File dir) {
        File[] files = dir.listFiles();
        if (files == null) return "absent";
        int n = 0;
        long bytes = 0, newest = 0;
        for (File f : files) {
            if (!f.isFile() || f.getName().startsWith(".")) continue;
            ++n;
            bytes += f.length();
            newest = Math.max(newest, f.lastModified());
        }
        Long age = newest == 0 ? null : (System.currentTimeMillis() - newest) / 1000;
        return n + " files, " + bytes + " bytes, newest " + (age == null ? "never" : age + " s ago");
    }

    /** The guest reads these, so they live in its own Library, not in the app's storage. */
    private static File dir(Context c, String name) {
        return new File(Kernel.home(c), GuestPaths.SMS + "/" + name);
    }

    private static void write(File dir, String name, String text) {
        File tmp = new File(dir, "." + name + ".tmp");
        try {
            try (FileOutputStream out = new FileOutputStream(tmp)) {
                out.write(text.getBytes(StandardCharsets.UTF_8));
            }
            File target = new File(dir, name);
            if (!tmp.renameTo(target)) throw new IOException("cannot publish " + name);
        } catch (IOException e) {
            tmp.delete();
            Log.w(TAG, "Cannot write a message file", e);
        }
    }

    private static String read(File file) throws IOException {
        byte[] data = new byte[(int) Math.min(file.length(), 64 * 1024)];
        try (java.io.FileInputStream in = new java.io.FileInputStream(file)) {
            int read = 0;
            while (read < data.length) {
                int n = in.read(data, read, data.length - read);
                if (n < 0) break;
                read += n;
            }
            return new String(data, 0, read, StandardCharsets.UTF_8);
        }
    }

    /** For the diagnostics: the directories and how many messages each holds, never a message. */
    static List<String> counts(Context c) {
        List<String> lines = new ArrayList<>();
        for (String name : new String[] {SmsRecord.INBOX, SmsRecord.OUTBOX, SmsRecord.SENT}) {
            File[] files = dir(c, name).listFiles();
            lines.add(name + ": " + (files == null ? 0 : files.length));
        }
        return lines;
    }

    // --- the guest's side: the SMS domain of telephony.sock (IDTL 0x02xx) ---

    /**
     * The guest's half of the bridge, registered once. A request it sends becomes a request file,
     * so the poll sends it and a request that arrives while the radio is busy is not lost; a
     * message it acknowledges is removed from {@code sms-in/}.
     */
    private static synchronized void attachChannel() {
        if (attached) return;
        attached = true;
        TelephonyLink.registerHandler(TelephonyLink.DOMAIN_SMS, new TelephonyLink.FrameHandler() {
            @Override public void onFrame(int type, int flags, byte[] payload) {
                if (payload == null || payload.length == 0) return;
                String text = new String(payload, StandardCharsets.UTF_8);
                ScheduledExecutorService executor = worker;
                Runnable task = () -> take(type, text);
                if (executor == null) {
                    take(type, text);
                    return;
                }
                try {
                    executor.execute(task);
                } catch (RejectedExecutionException stopped) {
                    take(type, text);
                }
            }

            @Override public void onGuestConnected() {
                // It may have missed what arrived while it was away: hand it the spool again.
                ScheduledExecutorService executor = worker;
                Context ctx = context;
                if (executor == null || ctx == null) return;
                try {
                    executor.execute(() -> replay(ctx));
                } catch (RejectedExecutionException stopped) {
                    // Stopped: the next start replays.
                }
            }
        });
    }

    /** A frame from the guest, on the worker. */
    private static void take(int type, String text) {
        Context c = context;
        if (c == null) return;
        SmsRecord record = SmsRecord.decode(text);
        if (record == null) return;
        if (type == SmsRecord.SEND) {
            // The same request twice (a resend after a lost answer) is one request.
            if (!SmsState.validName(record.uuid)) return;
            if (new File(dir(c, SmsRecord.OUTBOX), record.uuid).isFile()
                    || new File(dir(c, SmsRecord.SENT), record.uuid).isFile()) return;
            record.direction = "out";
            write(dir(c, SmsRecord.OUTBOX), record.uuid, record.encode());
            SmsRecord ack = new SmsRecord();
            ack.uuid = record.uuid;
            ack.state = "queued";
            send(SmsRecord.ACK, ack);
            return;
        }
        if (type == SmsRecord.ACK) {
            if (!SmsState.validName(record.uuid)) return;
            File message = new File(dir(c, SmsRecord.INBOX), record.uuid);
            if (message.isFile()) message.delete();
            return;
        }
        if (type == SmsRecord.SYNC) replay(c);
    }

    /** Every message the guest has not acknowledged yet, as frames. */
    private static void replay(Context c) {
        File[] messages = dir(c, SmsRecord.INBOX).listFiles();
        if (messages == null) return;
        for (File message : messages) {
            String name = message.getName();
            if (name.startsWith(".") || !message.isFile() || !SmsState.validName(name)) continue;
            try {
                SmsRecord record = SmsRecord.decode(read(message));
                if (record == null) continue;
                if (record.uuid == null || record.uuid.isEmpty()) record.uuid = name;
                send(SmsRecord.INCOMING, record);
            } catch (IOException e) {
                Log.w(TAG, "Cannot read a message to hand over", e);
            }
        }
    }

    /** A record as a frame of the SMS domain; a lost frame loses nothing, the files remain. */
    private static void send(int type, SmsRecord record) {
        try {
            TelephonyLink.sendFrame(type, 0, record.encode().getBytes(StandardCharsets.UTF_8));
        } catch (RuntimeException e) {
            Log.w(TAG, "Cannot hand a message to the guest", e);
        }
    }
}
