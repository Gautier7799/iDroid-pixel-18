// SPDX-License-Identifier: GPL-3.0-or-later

package dev.gautier7799.pixdroid;

import android.app.Application;

/**
 * The process the app runs in, from its first moment: where the boot's trace lives, and what is
 * written in it when an exception nothing caught takes the process down.
 *
 * Android ends a process whose thread threw, and with it the boot the thread was starting: the
 * dialog says only that the app stopped. The trace then says which thread, which exception and
 * which step of the boot it was in, and the next start reads it back (BootTrace.lastUnfinished),
 * so a crash leaves a reason on the phone instead of a tombstone only adb can read.
 */
public final class PixdroidApp extends Application {

    @Override
    public void onCreate() {
        super.onCreate();
        BootTrace.start(Kernel.diagnostics(this), "pid " + android.os.Process.myPid() + " started");
        // Why the process before this one ended, before this one can end the same way.
        ProcessExit.record(this);
        final Thread.UncaughtExceptionHandler previous = Thread.getDefaultUncaughtExceptionHandler();
        Thread.setDefaultUncaughtExceptionHandler((thread, t) -> {
            BootTrace.crash(thread == null ? "uncaught" : "uncaught/" + thread.getName(), t);
            if (previous != null) previous.uncaughtException(thread, t);
        });
    }
}
