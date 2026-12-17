// SPDX-License-Identifier: GPL-3.0-or-later

package dev.gautier7799.pixdroid;

import android.app.Activity;
import android.app.AlertDialog;
import android.app.PendingIntent;
import android.content.Context;
import android.content.Intent;
import android.content.pm.PackageInfo;
import android.content.pm.PackageInstaller;
import android.content.pm.PackageManager;
import android.content.pm.Signature;
import android.os.Handler;
import android.os.Looper;
import android.widget.LinearLayout;
import android.widget.TextView;

import java.io.File;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.security.MessageDigest;
import java.util.Locale;

/**
 * The settings' updater: asks GitHub for the newest release, downloads its APK here, checks that
 * it is signed with this app's own key, and hands it to the installer as a session of the app's
 * own package, which keeps this app's data (the installed system among it) and refuses an APK of
 * another key instead of replacing the app with it.
 *
 * The key check is the point: an APK signed with another key cannot be installed over this app,
 * and the only way Android would take it is an uninstall first, which deletes files/root. Said
 * before the installer is asked, so that the app is never the one that costs the system.
 */
final class Updater {
    private static final String APK = "update.apk";
    private static final Handler MAIN = new Handler(Looper.getMainLooper());

    /** Where a running dialog shows its line; null once it is gone. */
    private static TextView status;

    private Updater() {}

    static void open(Activity a) {
        LinearLayout body = new LinearLayout(a);
        body.setOrientation(LinearLayout.VERTICAL);
        int pad = Math.round(20 * a.getResources().getDisplayMetrics().density);
        body.setPadding(pad, pad, pad, pad);
        TextView line = new TextView(a);
        line.setText(a.getString(R.string.updater_idle, UpdateCheck.currentVersion(a)));
        body.addView(line);
        status = line;
        AlertDialog dialog = new AlertDialog.Builder(a)
                .setTitle(R.string.updater_title)
                .setView(body)
                .setPositiveButton(R.string.updater_check, null)
                .setNeutralButton(R.string.updater_install, null)
                .setNegativeButton(android.R.string.cancel, null)
                .create();
        dialog.show();
        dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener(v -> check(a));
        dialog.getButton(AlertDialog.BUTTON_NEUTRAL).setOnClickListener(v -> downloadAndInstall(a));
        dialog.setOnDismissListener(d -> status = null);
    }

    /** The newest release this build may take, or the reason there is none. */
    private static void check(Activity a) {
        say(a, R.string.updater_checking);
        UpdateCheck.check(a, (newer, error) -> {
            if (error != null) {
                say(a, R.string.updater_failed, error);
                return;
            }
            if (newer == null) {
                say(a, R.string.updater_current, UpdateCheck.currentVersion(a));
                return;
            }
            say(a, R.string.updater_available, newer.version, newer.download);
        });
    }

    private static void downloadAndInstall(Activity a) {
        say(a, R.string.updater_checking);
        UpdateCheck.check(a, (newer, error) -> {
            if (error != null) {
                say(a, R.string.updater_failed, error);
                return;
            }
            if (newer == null) {
                say(a, R.string.updater_current, UpdateCheck.currentVersion(a));
                return;
            }
            say(a, R.string.updater_downloading, newer.version);
            new Thread(() -> {
                try {
                    File apk = fetch(a, newer.download);
                    String why = keyMismatch(a, apk);
                    if (why != null) {
                        say(a, R.string.updater_key_mismatch, why);
                        apk.delete();
                        return;
                    }
                    String sum = sha256(apk);
                    MAIN.post(() -> say(a, R.string.updater_verified, newer.version,
                            apk.length() / (1024 * 1024), sum.substring(0, 16)));
                    install(a, apk);
                } catch (Exception e) {
                    MAIN.post(() -> say(a, R.string.updater_failed, reason(e)));
                }
            }, "updater-download").start();
        });
    }

    /** The release's APK, in this app's cache, its bytes as the release has them. */
    private static File fetch(Context c, String url) throws Exception {
        File out = new File(c.getCacheDir(), APK);
        HttpURLConnection h = (HttpURLConnection) new URL(url).openConnection();
        h.setConnectTimeout(20000);
        h.setReadTimeout(60000);
        h.setInstanceFollowRedirects(true);
        h.setRequestProperty("User-Agent", "Pixdroid/" + UpdateCheck.currentVersion(c));
        try (InputStream in = h.getInputStream(); OutputStream o = new FileOutputStream(out)) {
            byte[] buf = new byte[1 << 16];
            for (int n; (n = in.read(buf)) > 0; ) o.write(buf, 0, n);
        } finally {
            h.disconnect();
        }
        return out;
    }

    /**
     * Why the APK at `apk` cannot replace this app, or null where it can: its signers and this
     * app's must share a certificate, which Android itself requires of an update.
     */
    private static String keyMismatch(Context c, File apk) {
        PackageManager pm = c.getPackageManager();
        String[] theirs = signers(pm, apk.getPath());
        String[] ours = signers(pm, c.getPackageName());
        if (theirs.length == 0) return c.getString(R.string.updater_unsigned);
        for (String t : theirs)
            for (String o : ours)
                if (t.equals(o)) return null;
        return theirs[0].substring(0, 16) + " / " + (ours.length > 0 ? ours[0].substring(0, 16) : "?");
    }

    /** The SHA-256 of each signer certificate, the APK's or an installed package's. */
    private static String[] signers(PackageManager pm, String apkOrPackage) {
        try {
            PackageInfo info = apkOrPackage.endsWith(".apk")
                    ? pm.getPackageArchiveInfo(apkOrPackage, PackageManager.GET_SIGNING_CERTIFICATES)
                    : pm.getPackageInfo(apkOrPackage, PackageManager.GET_SIGNING_CERTIFICATES);
            if (info == null) return new String[0];
            // GET_SIGNING_CERTIFICATES is API 28's: an older platform answers signingInfo nil and
            // the signatures field instead.
            Signature[] s = info.signingInfo != null
                    ? info.signingInfo.getApkContentsSigners()
                    : info.signatures;
            if (s == null) return new String[0];
            String[] out = new String[s.length];
            MessageDigest d = MessageDigest.getInstance("SHA-256");
            for (int i = 0; i < s.length; i++) out[i] = hex(d.digest(s[i].toByteArray()));
            return out;
        } catch (Exception e) {
            return new String[0];
        }
    }

    /** Hands the APK to the installer as a session of this package: its data stays. */
    private static void install(Context c, File apk) throws Exception {
        PackageInstaller pi = c.getPackageManager().getPackageInstaller();
        PackageInstaller.SessionParams p = new PackageInstaller.SessionParams(
                PackageInstaller.SessionParams.MODE_FULL_INSTALL);
        p.setAppPackageName(c.getPackageName());
        int id = pi.createSession(p);
        try (PackageInstaller.Session s = pi.openSession(id);
             InputStream in = new java.io.FileInputStream(apk);
             OutputStream o = s.openWrite("base.apk", 0, apk.length())) {
            byte[] buf = new byte[1 << 16];
            long total = 0;
            for (int n; (n = in.read(buf)) > 0; ) {
                o.write(buf, 0, n);
                total += n;
            }
            s.fsync(o);
            s.commit(PendingIntent.getBroadcast(c, id,
                    new Intent(c, UpdaterReceiver.class).putExtra(Intent.EXTRA_PACKAGE_NAME, c.getPackageName()),
                    PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE).getIntentSender());
        }
    }

    /** Said on the main thread, into the dialog's line where it is still up. */
    static void say(Activity a, int string, Object... args) {
        String text = a.getString(string, args);
        MAIN.post(() -> {
            TextView t = status;
            if (t != null) t.setText(text);
        });
        android.util.Log.i("Pixdroid", "updater: " + text);
    }

    private static String sha256(File f) throws Exception {
        MessageDigest d = MessageDigest.getInstance("SHA-256");
        try (InputStream in = new java.io.FileInputStream(f)) {
            byte[] buf = new byte[1 << 16];
            for (int n; (n = in.read(buf)) > 0; ) d.update(buf, 0, n);
        }
        return hex(d.digest());
    }

    private static String hex(byte[] b) {
        StringBuilder s = new StringBuilder(b.length * 2);
        for (byte x : b) s.append(String.format(Locale.ROOT, "%02x", x));
        return s.toString();
    }

    private static String reason(Exception e) {
        String m = e.getMessage();
        return m == null || m.isEmpty() ? e.getClass().getSimpleName() : m;
    }
}
