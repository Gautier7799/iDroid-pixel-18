// SPDX-License-Identifier: GPL-3.0-or-later

package dev.gautier7799.pixdroid;

import android.app.ActivityManager;
import android.app.ApplicationExitInfo;
import android.content.Context;
import android.os.Build;
import android.util.Log;

import java.io.File;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.util.List;

/**
 * Why the last process of this app ended, as Android remembers it, written into the boot's trace.
 *
 * A process that Android ends - a Java crash, a native crash, an ANR, the system's memory - leaves
 * the dialog and nothing else the person with the phone can read. ActivityManager keeps the reason
 * (and, for a crash, the tombstone: the signal, the library and the frames), and an app may read
 * its own. So the reason and the tombstone's end are written into the trace on the next start,
 * which makes a crash reportable by sharing the logs instead of by attaching adb.
 */
final class ProcessExit {
    private static final String PREFS = "process-exit";
    private static final String RECORDED = "recorded";  // the newest entry already in the trace
    private static final long TOMBSTONE = 32 * 1024;
    private static final int ENTRIES = 3;

    private ProcessExit() { }

    static void record(Context c) {
        if (Build.VERSION.SDK_INT < 30) return;  // getHistoricalProcessExitReasons is Android 11's
        try {
            ActivityManager am = c.getSystemService(ActivityManager.class);
            if (am == null) return;
            List<ApplicationExitInfo> exits =
                    am.getHistoricalProcessExitReasons(c.getPackageName(), 0, ENTRIES);
            long newest = c.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getLong(RECORDED, 0);
            long latest = newest;
            for (ApplicationExitInfo exit : exits) {
                if (exit.getTimestamp() <= newest) continue;  // already written by an earlier start
                latest = Math.max(latest, exit.getTimestamp());
                BootTrace.note("last process: " + describe(exit));
                if (exit.getReason() == ApplicationExitInfo.REASON_CRASH
                        || exit.getReason() == ApplicationExitInfo.REASON_CRASH_NATIVE
                        || exit.getReason() == ApplicationExitInfo.REASON_ANR) {
                    BootTrace.note("last process trace:\n" + tombstone(c, exit));
                }
            }
            if (latest != newest) c.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
                    .edit().putLong(RECORDED, latest).apply();
        } catch (Throwable t) {
            // Reading the reasons is a report, never a reason to fail a start.
            Log.w("Pixdroid", "cannot read the last process's exit", t);
        }
    }

    private static String describe(ApplicationExitInfo exit) {
        StringBuilder s = new StringBuilder()
                .append(reason(exit.getReason()))
                .append(" status=").append(exit.getStatus())
                .append(" when=").append(java.time.Instant.ofEpochMilli(exit.getTimestamp()))
                .append(" process=").append(exit.getProcessName())
                .append(" importance=").append(exit.getImportance());
        CharSequence description = exit.getDescription();
        if (description != null && description.length() > 0) s.append(" says=").append(description);
        return s.toString();
    }

    static String reason(int reason) {
        switch (reason) {
            case ApplicationExitInfo.REASON_EXIT_SELF: return "exit-self";
            case ApplicationExitInfo.REASON_SIGNALED: return "signaled";
            case ApplicationExitInfo.REASON_LOW_MEMORY: return "low-memory";
            case ApplicationExitInfo.REASON_CRASH: return "crash";
            case ApplicationExitInfo.REASON_CRASH_NATIVE: return "crash-native";
            case ApplicationExitInfo.REASON_ANR: return "anr";
            case ApplicationExitInfo.REASON_INITIALIZATION_FAILURE: return "initialization-failure";
            case ApplicationExitInfo.REASON_PERMISSION_CHANGE: return "permission-change";
            case ApplicationExitInfo.REASON_EXCESSIVE_RESOURCE_USAGE: return "excessive-resource-usage";
            case ApplicationExitInfo.REASON_USER_REQUESTED: return "user-requested";
            case ApplicationExitInfo.REASON_USER_STOPPED: return "user-stopped";
            case ApplicationExitInfo.REASON_DEPENDENCY_DIED: return "dependency-died";
            case ApplicationExitInfo.REASON_FREEZER: return "freezer";
            case ApplicationExitInfo.REASON_PACKAGE_STATE_CHANGE: return "package-state-change";
            case ApplicationExitInfo.REASON_PACKAGE_UPDATED: return "package-updated";
            default: return "reason-" + reason;
        }
    }

    /** The end of the tombstone: the signal, the abort message and the frames nearest it. */
    private static String tombstone(Context c, ApplicationExitInfo exit) {
        try (InputStream in = exit.getTraceInputStream()) {
            if (in == null) return "(no trace: Android keeps one for a debuggable app only)";
            File kept = new File(Kernel.diagnostics(c), "last-process-trace.txt");
            try (OutputStream out = new FileOutputStream(kept)) {
                byte[] buf = new byte[8192];
                int n;
                while ((n = in.read(buf)) > 0) out.write(buf, 0, n);
            }
            long length = kept.length();
            if (length > TOMBSTONE) {  // the end of a tombstone holds the backtrace
                byte[] tail = new byte[(int) TOMBSTONE];
                try (java.io.RandomAccessFile f = new java.io.RandomAccessFile(kept, "r")) {
                    f.seek(length - TOMBSTONE);
                    f.readFully(tail);
                }
                return new String(tail, StandardCharsets.UTF_8);
            }
            return new String(java.nio.file.Files.readAllBytes(kept.toPath()), StandardCharsets.UTF_8);
        } catch (Throwable t) {
            return "(" + BootTrace.describe(t) + ")";
        }
    }
}
