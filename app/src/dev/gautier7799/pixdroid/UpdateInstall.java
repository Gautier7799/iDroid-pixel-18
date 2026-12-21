// SPDX-License-Identifier: GPL-3.0-or-later

package dev.gautier7799.pixdroid;

import android.app.Activity;
import android.app.AlertDialog;
import android.app.PendingIntent;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.content.pm.PackageInfo;
import android.content.pm.PackageInstaller;
import android.content.pm.PackageManager;
import android.content.pm.Signature;
import android.net.Uri;
import android.os.Build;
import android.provider.Settings;
import android.widget.LinearLayout;
import android.widget.ProgressBar;
import android.widget.TextView;

import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.security.MessageDigest;

/**
 * Downloads a release's APK, checks that it is this app's and newer, and hands it to the
 * installer as a session. The system asks for confirmation and installs it over the running
 * app: same package, so its data and the guest's stay as they are.
 */
final class UpdateInstall {
    private static final String ACTION = "dev.gautier7799.pixdroid.UPDATE_STATUS";

    private UpdateInstall() {
    }

    /** An APK can only be installed over one signed with the same key, and only if newer. */
    static boolean newer(long installed, long candidate) {
        return candidate > installed;
    }

    /** Only an HTTPS link to a file named .apk is an update; anything else is a page. */
    static boolean apkUrl(String url) {
        return url != null && url.startsWith("https://") && url.toLowerCase(java.util.Locale.ROOT).endsWith(".apk");
    }

    /** The SHA-256 of a signing certificate, as the settings page and the log show it. */
    static String fingerprint(Signature s) throws Exception {
        byte[] digest = MessageDigest.getInstance("SHA-256").digest(s.toByteArray());
        StringBuilder out = new StringBuilder();
        for (byte b : digest) out.append(String.format("%02X:", b));
        return out.length() == 0 ? "" : out.substring(0, out.length() - 1);
    }

    /** Downloads and installs r.download, reporting to the dialog it puts up. */
    static void start(Activity a, UpdateCheck.Release r) {
        if (!apkUrl(r.download)) {  // the release page: no file to install
            UpdateCheck.open(a, r.download);
            return;
        }
        if (Build.VERSION.SDK_INT >= 26 && !a.getPackageManager().canRequestPackageInstalls()) {
            allow(a);
            return;
        }
        LinearLayout box = new LinearLayout(a);
        box.setOrientation(LinearLayout.VERTICAL);
        int pad = (int) (24 * a.getResources().getDisplayMetrics().density);
        box.setPadding(pad, pad / 2, pad, 0);
        TextView message = new TextView(a);
        ProgressBar bar = new ProgressBar(a, null, android.R.attr.progressBarStyleHorizontal);
        bar.setMax(100);
        box.addView(message);
        box.addView(bar);
        AlertDialog dialog = Dialogs.builder(a)
                .setTitle(a.getString(R.string.update_download_title, r.version))
                .setView(box)
                .setNegativeButton(R.string.update_cancel, null)
                .create();
        dialog.setCanceledOnTouchOutside(false);
        dialog.show();
        download(a, r, dialog, message, bar);
    }

    private static void download(Activity a, UpdateCheck.Release r, AlertDialog dialog,
                                 TextView message, ProgressBar bar) {
        message.setText(R.string.update_downloading);
        bar.setProgress(0);
        new Thread(() -> {
            File dir = new File(a.getCacheDir(), "update");
            if (!dir.isDirectory() && !dir.mkdirs()) {
                fail(a, dialog, message, bar, r, a.getString(R.string.update_no_cache));
                return;
            }
            File apk = new File(dir, "Pixdroid.apk");
            try {
                HttpURLConnection h = (HttpURLConnection) new URL(r.download).openConnection();
                h.setConnectTimeout(15_000);
                h.setReadTimeout(30_000);
                h.setRequestProperty("User-Agent", "Pixdroid/" + UpdateCheck.currentVersion(a));
                int code = h.getResponseCode();
                if (code != 200) throw new java.io.IOException("HTTP " + code);
                long total = h.getContentLengthLong();
                try (InputStream in = h.getInputStream(); OutputStream out = new FileOutputStream(apk)) {
                    byte[] buf = new byte[64 * 1024];
                    long done = 0;
                    for (int n; (n = in.read(buf)) > 0; ) {
                        out.write(buf, 0, n);
                        done += n;
                        if (total > 0) {
                            int percent = (int) (done * 100 / total);
                            a.runOnUiThread(() -> bar.setProgress(percent));
                        }
                    }
                } finally {
                    h.disconnect();
                }
                String problem = verify(a, apk);
                if (problem != null) {
                    fail(a, dialog, message, bar, r, problem);
                    return;
                }
                install(a, apk, dialog, message, bar);
            } catch (Exception e) {
                fail(a, dialog, message, bar, r, e.getMessage() != null ? e.getMessage() : e.getClass().getSimpleName());
            }
        }, "update-download").start();
    }

    @SuppressWarnings("deprecation")
    private static long versionCode(PackageInfo p) {
        return Build.VERSION.SDK_INT >= 28 ? p.getLongVersionCode() : p.versionCode;
    }

    /** Why this file cannot update the app, or null when it can. */
    private static String verify(Activity a, File apk) throws Exception {
        PackageManager pm = a.getPackageManager();
        PackageInfo candidate = pm.getPackageArchiveInfo(apk.getAbsolutePath(),
                PackageManager.GET_SIGNING_CERTIFICATES);
        if (candidate == null) return a.getString(R.string.update_not_apk);
        if (!a.getPackageName().equals(candidate.packageName))
            return a.getString(R.string.update_other_app, candidate.packageName);
        PackageInfo installed = pm.getPackageInfo(a.getPackageName(), PackageManager.GET_SIGNING_CERTIFICATES);
        long was = versionCode(installed), now = versionCode(candidate);
        if (!newer(was, now)) return a.getString(R.string.update_not_newer, candidate.versionName);
        Signature[] mine = installed.signingInfo == null ? null : installed.signingInfo.getApkContentsSigners();
        Signature[] theirs = candidate.signingInfo == null ? null : candidate.signingInfo.getApkContentsSigners();
        if (mine == null || theirs == null || mine.length == 0 || theirs.length == 0)
            return a.getString(R.string.update_unsigned);
        if (!mine[0].equals(theirs[0]))
            return a.getString(R.string.update_other_key, fingerprint(theirs[0]), fingerprint(mine[0]));
        return null;
    }

    /**
     * Whether a session status ends it. The user's confirmation does not: the installer sends the
     * outcome of the install in a second broadcast, after the system's own dialog.
     */
    static boolean isFinal(int state) {
        return state != PackageInstaller.STATUS_PENDING_USER_ACTION;
    }

    /** A session hands the file to the installer; the system asks before it replaces the app. */
    private static void install(Activity a, File apk, AlertDialog dialog, TextView message, ProgressBar bar)
            throws Exception {
        PackageInstaller installer = a.getPackageManager().getPackageInstaller();
        PackageInstaller.SessionParams params =
                new PackageInstaller.SessionParams(PackageInstaller.SessionParams.MODE_FULL_INSTALL);
        params.setAppPackageName(a.getPackageName());
        int id = installer.createSession(params);
        PackageInstaller.Session session = installer.openSession(id);
        try (InputStream in = new FileInputStream(apk);
             OutputStream out = session.openWrite("base.apk", 0, apk.length())) {
            byte[] buf = new byte[64 * 1024];
            for (int n; (n = in.read(buf)) > 0; ) out.write(buf, 0, n);
            session.fsync(out);
        }
        a.runOnUiThread(() -> message.setText(R.string.update_installing));
        PendingIntent done = PendingIntent.getBroadcast(a, id,
                new Intent(ACTION).setPackage(a.getPackageName()),
                PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_MUTABLE);
        // The system answers after its own dialog, possibly after this activity is gone.
        Context receiver = a.getApplicationContext();
        BroadcastReceiver status = new BroadcastReceiver() {
            @Override
            public void onReceive(Context c, Intent i) {
                int state = i.getIntExtra(PackageInstaller.EXTRA_STATUS, PackageInstaller.STATUS_FAILURE);
                if (!isFinal(state)) {
                    Intent confirm = i.getParcelableExtra(Intent.EXTRA_INTENT);
                    if (confirm != null) {
                        confirm.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
                        a.startActivity(confirm);
                    }
                    a.runOnUiThread(() -> message.setText(R.string.update_confirm));
                    return;
                }
                if (state == PackageInstaller.STATUS_SUCCESS) {
                    a.runOnUiThread(dialog::dismiss);
                } else {
                    String why = i.getStringExtra(PackageInstaller.EXTRA_STATUS_MESSAGE);
                    a.runOnUiThread(() -> {
                        message.setText(a.getString(R.string.update_install_failed,
                                why != null ? why : String.valueOf(state)));
                        bar.setProgress(0);
                    });
                }
                try {
                    receiver.unregisterReceiver(this);
                } catch (IllegalArgumentException ignored) {
                }
            }
        };
        IntentFilter filter = new IntentFilter(ACTION);
        if (Build.VERSION.SDK_INT >= 33) receiver.registerReceiver(status, filter, Context.RECEIVER_NOT_EXPORTED);
        else receiver.registerReceiver(status, filter);
        session.commit(done.getIntentSender());
        session.close();
    }

    /** Android asks the user to allow this app to install packages; there is no way around it. */
    private static void allow(Activity a) {
        new AlertDialog.Builder(a)
                .setTitle(R.string.update_allow_title)
                .setMessage(R.string.update_allow_detail)
                .setPositiveButton(R.string.update_allow_open, (d, w) -> {
                    try {
                        a.startActivity(new Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES,
                                Uri.parse("package:" + a.getPackageName())));
                    } catch (RuntimeException e) {
                        UpdateCheck.open(a, "https://github.com/" + UpdateCheck.REPO + "/releases/latest");
                    }
                })
                .setNegativeButton(R.string.update_cancel, null)
                .show();
    }

    private static void fail(Activity a, AlertDialog dialog, TextView message, ProgressBar bar,
                             UpdateCheck.Release r, String reason) {
        a.runOnUiThread(() -> {
            message.setText(a.getString(R.string.update_download_failed, reason));
            bar.setProgress(0);
            dialog.setButton(AlertDialog.BUTTON_POSITIVE, a.getString(R.string.update_retry),
                    (d, w) -> download(a, r, dialog, message, bar));
            dialog.setButton(AlertDialog.BUTTON_NEUTRAL, a.getString(R.string.update_page),
                    (d, w) -> UpdateCheck.open(a, r.page));
        });
    }
}
