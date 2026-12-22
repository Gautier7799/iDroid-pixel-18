// SPDX-License-Identifier: GPL-3.0-or-later

package dev.gautier7799.pixdroid;

import android.Manifest;
import android.app.Activity;
import android.content.ContentResolver;
import android.content.Context;
import android.content.SharedPreferences;
import android.content.pm.PackageManager;
import android.database.ContentObserver;
import android.database.Cursor;
import android.net.Uri;
import android.os.Handler;
import android.os.Looper;
import android.provider.Telephony;
import android.telephony.SmsManager;
import android.util.Log;

import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.Executors;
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

    private static Context context;
    private static ContentObserver observer;
    private static ScheduledExecutorService worker;
    private static boolean running;

    private SmsLink() {}

    static void ask(Activity a) {
        if (granted(a)) return;
        SharedPreferences prefs = a.getSharedPreferences("panel", Context.MODE_PRIVATE);
        if (prefs.getBoolean(ASKED, false)) return;
        prefs.edit().putBoolean(ASKED, true).apply();
        a.requestPermissions(new String[] {Manifest.permission.SEND_SMS, Manifest.permission.READ_SMS},
                REQUEST);
    }

    static boolean granted(Context c) {
        return c.checkSelfPermission(Manifest.permission.SEND_SMS) == PackageManager.PERMISSION_GRANTED
                && c.checkSelfPermission(Manifest.permission.READ_SMS) == PackageManager.PERMISSION_GRANTED;
    }

    static synchronized void start(Context c) {
        if (!granted(c)) return;
        context = c.getApplicationContext();
        if (running) {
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
        readInbox();
        worker.scheduleWithFixedDelay(SmsLink::sendRequests, 0, POLL_MS, TimeUnit.MILLISECONDS);
    }

    static synchronized void stop() {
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
            if (!request.isFile() || request.getName().startsWith(".")) continue;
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
            record.state = send(c, record.address, record.body);
            write(dir(c, SmsRecord.SENT), request.getName(), record.encode());
            request.delete();
        }
    }

    /** "sent", or why not; the guest reads the state and shows it, nothing is retried silently. */
    private static String send(Context c, String address, String body) {
        if (address == null || address.isEmpty()) return "failed: address";
        if (body == null || body.isEmpty()) return "failed: empty";
        try {
            SmsManager manager = SmsManager.getDefault();
            if (manager == null) return "failed: no radio";
            ArrayList<String> parts = manager.divideMessage(body);
            if (parts != null && parts.size() > 1)
                manager.sendMultipartTextMessage(address, null, parts, null, null);
            else
                manager.sendTextMessage(address, null, body, null, null);
            return "sent";
        } catch (SecurityException e) {
            return "failed: permission";
        } catch (IllegalArgumentException e) {
            return "failed: address";
        } catch (RuntimeException e) {
            Log.w(TAG, "The phone could not send a message", e);
            return "failed: radio";
        }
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
}
