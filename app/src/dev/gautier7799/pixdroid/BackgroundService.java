// SPDX-License-Identifier: GPL-3.0-or-later

package dev.gautier7799.pixdroid;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.app.Service;
import android.content.Context;
import android.content.Intent;
import android.os.IBinder;
import android.util.Log;

import java.util.concurrent.atomic.AtomicInteger;

/**
 * Keeps the app's process, and with it iOS, running while the app is not on the screen: a
 * foreground service with a quiet notification. Without it the system ended the process
 * soon after the user went elsewhere (seen on the Galaxy S24 Ultra), so iOS's timers and
 * notifications stopped, and the next visit booted iOS again. Kernel starts it as a boot
 * begins, while the app is in the foreground (a background start is refused), and stops it
 * when the system ends: a failed boot, its end, a shut down or a device switch.
 */
public final class BackgroundService extends Service {
    static final String STOP_ON_REMOVE = "stopPhoneOnTaskRemoval";
    private static final String CHANNEL = "running";
    private static final int NOTIFICATION = 2;

    private static volatile BackgroundService running;
    /** Whether the system is meant to run: a swipe that comes after stop() says nothing. */
    private static volatile boolean wanted;
    /**
     * How often the user asked for the device (main thread). Swiping the panel away ends the iOS of
     * the opening before it, also one that is still starting, and none asked for since. Android
     * tells of a swipe only while the service runs.
     */
    private static int openings;
    /** The opening whose iOS runs or starts. A safe mode asked for and then refused never gets here. */
    private static final AtomicInteger current = new AtomicInteger();
    private static int swiped = -1;  // the last opening swiped away with STOP_ON_REMOVE on (main thread)
    private static int ended = -1;  // the last one whose iOS that ended, or would have (under Kernel.class)

    /** The user asks for the device now (main thread). The opening's number, for opened(). */
    static int ask() {
        return ++openings;
    }

    /** What was asked for replaces what ran: a swipe before it no longer counts. */
    static void opened(int opening) {
        current.accumulateAndGet(opening, Math::max);
    }

    /** Whether `asked` was swiped away, and nothing asked for since (main thread). */
    static boolean swipedSince(int asked) {
        return swiped >= asked && swiped == openings;
    }

    /** Whether the panel was swiped away after `asked` and not opened again since (under Kernel.class). */
    static boolean swipedAway(int asked) {
        return ended >= Math.max(asked, current.get());
    }

    static void start(Context c) {
        wanted = true;
        try {
            c.startForegroundService(new Intent(c, BackgroundService.class));
        } catch (RuntimeException e) {  // ForegroundServiceStartNotAllowedException, and the like
            Log.w("Pixdroid", "cannot keep iOS running in the background", e);
        }
    }

    /** The system has ended: the notification goes, and the process is no longer held. */
    static void stop() {
        wanted = false;
        // iOS stops with this process: what carries the phone's messages stops with it.
        // While the app is off-screen but still running, SmsLink keeps collecting.
        SmsLink.stop();
        BackgroundService s = running;
        if (s != null) s.stopSelf();
    }

    @Override
    protected void attachBaseContext(Context base) {
        super.attachBaseContext(AppLanguage.wrap(base));
    }

    @Override
    public int onStartCommand(Intent intent, int flags, int startId) {
        CharSequence title = Device.current(this).words(getString(R.string.running_title));
        NotificationManager nm = getSystemService(NotificationManager.class);
        nm.createNotificationChannel(new NotificationChannel(CHANNEL, getString(R.string.running_channel),
                NotificationManager.IMPORTANCE_LOW));  // (MIN makes the system add a louder notice)
        PendingIntent open = PendingIntent.getActivity(this, 0,
                new Intent(this, MainActivity.class).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
                PendingIntent.FLAG_IMMUTABLE);
        Notification n = new Notification.Builder(this, CHANNEL)
                .setSmallIcon(R.drawable.ic_launcher_monochrome)
                .setContentTitle(title)
                .setContentText(getString(R.string.running_text))
                .setContentIntent(open)
                .setOngoing(true)
                .build();
        startForeground(NOTIFICATION, n);
        running = this;  // not before: Android ends the app if stop() comes ahead of startForeground
        // Not restarted by the system: a new process has no system running until a boot.
        return START_NOT_STICKY;
    }

    @Override
    public void onTaskRemoved(Intent rootIntent) {
        // Settings has its own task. Removing it must never end the guest.
        if (rootIntent == null || !new android.content.ComponentName(this, MainActivity.class)
                .equals(rootIntent.getComponent()) || Device.current(this) != Device.PHONE
                || !getSharedPreferences("panel", MODE_PRIVATE).getBoolean(STOP_ON_REMOVE, false)) return;
        int opening = swiped = openings;  // not the boot's number: that moves on while iOS starts or restarts
        Context app = getApplicationContext();
        new Thread(() -> {
            synchronized (Kernel.class) {
                if (Device.current(app) != Device.PHONE || DownloadService.running() || Installer.busy()
                        || !app.getSharedPreferences("panel", MODE_PRIVATE).getBoolean(STOP_ON_REMOVE, false)) return;
                // The callback can arrive after the user already reopened the panel.
                try {
                    android.app.ActivityManager am = app.getSystemService(android.app.ActivityManager.class);
                    for (android.app.ActivityManager.AppTask task : am.getAppTasks()) {
                        Intent base = task.getTaskInfo().baseIntent;
                        if (base == null || rootIntent.getComponent().equals(base.getComponent())) return;
                    }
                } catch (RuntimeException e) {
                    return;  // Cannot verify that the panel is gone.
                }
                if (new InstallJobs(Device.PHONE.home(app)).guestBusy()) return;
                ended = Math.max(ended, opening);  // also for a safe mode that still waits for this lock
                if (!wanted || current.get() > opening) return;
                // A reattached guest has no BootStats. Verify its live panel under the boot lock.
                if (Kernel.stats == null && !Kernel.panelAnswers(app)) return;
                Kernel.restart(app);  // stops and waits for disconnect, the next launch boots
            }
        }, "removed-panel").start();
    }

    @Override
    public void onDestroy() {
        if (running == this) running = null;
        super.onDestroy();
    }

    @Override
    public IBinder onBind(Intent intent) {
        return null;
    }
}
