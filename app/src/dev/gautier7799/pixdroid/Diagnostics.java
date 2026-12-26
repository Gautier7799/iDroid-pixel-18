// SPDX-License-Identifier: GPL-3.0-or-later

package dev.gautier7799.pixdroid;

import android.Manifest;
import android.content.Context;
import android.content.pm.PackageManager;
import android.os.Build;

import java.io.File;
import java.util.Date;

/**
 * The part of a report that answers "did the phone's network and messages reach the guest?":
 * what Android reports about the SIM, the link's socket and the files the guest reads. It is
 * written into the logs' ZIP as {@code diagnostics.txt}.
 *
 * Nothing here reads a message body, a phone number, an ICCID or an IMSI: the states are the
 * ones {@link CellStatusMonitor} already sends the guest, and file entries are sizes and ages.
 */
final class Diagnostics {
    private static final String[] PERMISSIONS = {
        Manifest.permission.READ_PHONE_STATE,
        Build.VERSION.SDK_INT >= 33 ? "android.permission.READ_BASIC_PHONE_STATE" : null,
        Manifest.permission.READ_SMS,
        Manifest.permission.SEND_SMS,
        Manifest.permission.RECEIVE_SMS,
        Manifest.permission.ACCESS_NETWORK_STATE,
        Manifest.permission.POST_NOTIFICATIONS,
    };

    private Diagnostics() { }

    static String text(Context c) {
        StringBuilder s = new StringBuilder("Pixdroid diagnostics\nCollected ").append(new Date())
                .append("\n\n[this device and app]\n").append(SettingsActivity.device(c));
        s.append("\n[permissions]\n");
        for (String permission : PERMISSIONS) {
            if (permission != null) s.append("  ").append(permission).append('=')
                    .append(granted(c, permission)).append('\n');
        }
        s.append("\n[cellular]\n  ").append(CellStatusMonitor.diagnosticSummary());
        s.append("\n[links]\n  ").append(TelephonyLink.diagnosticSummary(c));

        File home = Kernel.home(c);
        s.append("\n[network files]\n");
        // The saved route itself is never printed, only whether the guest has a default one.
        s.append("  network-v4: ").append(file(home, "network-v4"))
                .append(" default=").append(NetworkSummary.ipv4(new File(home, "network-v4"))).append('\n');
        s.append("  network-dns: ").append(file(home, "network-dns"))
                .append(" servers=").append(lines(new File(home, "network-dns"))).append('\n');
        s.append("  network-dns.lock: ").append(file(home, "network-dns.lock")).append('\n');
        s.append("  telephony.sock: ").append(file(home, "telephony.sock")).append('\n');

        s.append("\n[sms]\n  ").append(SmsLink.diagnosticSummary(c));
        return s.toString();
    }

    private static String granted(Context c, String permission) {
        return c.checkSelfPermission(permission) == PackageManager.PERMISSION_GRANTED ? "granted" : "denied";
    }

    /** "present, 128 bytes, 12 s old" or "absent": what a report may say about one file. */
    private static String file(File home, String name) {
        File f = new File(home, name);
        if (!f.exists()) return "absent";
        return "present, " + f.length() + " bytes, "
                + (System.currentTimeMillis() - f.lastModified()) / 1000 + " s old";
    }

    /** How many resolvers the app published, never which ones. */
    private static String lines(File f) {
        if (!f.isFile()) return "0";
        int n = 0;
        try (java.io.BufferedReader in = new java.io.BufferedReader(
                new java.io.InputStreamReader(new java.io.FileInputStream(f), "UTF-8"))) {
            while (in.readLine() != null && n < 8) ++n;
        } catch (java.io.IOException ignored) {
            return "unreadable";
        }
        return Integer.toString(n);
    }
}
