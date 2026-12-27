# SPDX-License-Identifier: GPL-3.0-or-later
"""Boot with the app's own code around it, leave while it prepares, and see what becomes of the background service and of iOS."""

from pathlib import Path
import re
import shutil
import subprocess
import tempfile
import unittest

PANEL = Path(__file__).resolve().parents[2] / "app/src/dev/idroid/panel"


def block(source, signature):
    start = source.index(signature)
    end = source.index("{", start) + 1
    depth = 1
    while depth:
        depth += (source[end] == "{") - (source[end] == "}")
        end += 1
    return source[start:end]


def blocks(name, *signatures):
    source = (PANEL / name).read_text(encoding="utf-8")
    return "\n".join(block(source, s) for s in signatures if s in source)


TEST = r"""
import java.io.File;

class RefusedException extends RuntimeException {}

/** Android starts a service for an app on the screen or kept by one, and ends an app whose service goes too early. */
class Context {
    static boolean front, foreground, crashed, pending;
    void startForegroundService(Intent i) {
        if (!front && !foreground) throw new RefusedException();
        pending = true;
    }
    File getFilesDir() { return new File("."); }
}
class Intent {
    Intent(Context c, Class<?> service) {}
    int getIntExtra(String key, int none) { return none; }
}
class Log { static int warnings; static void w(String tag, String what, Throwable t) { warnings++; } }
class WatchActivity {
    static final boolean companion = false;
    static class KeepAlive {}
    static boolean available(Context c) { return true; }
    static <T> T locked(Context c, java.util.function.Supplier<T> action) { return action.get(); }
}

class BackgroundService {
    static final String KEY = "key";
    static final int START_NOT_STICKY = 2;
    static volatile BackgroundService running;
    static volatile boolean wanted;
    static Runnable showing;
    void tap(int key) {}
    void stopSelf(int id) { stopSelf(); }
    void stopSelf() {
        if (!Context.foreground) Context.crashed = true;
        Context.foreground = false;
        if (running == this) running = null;
    }
    void show() {
        if (showing != null) showing.run();
        Context.foreground = true;
    }
    __SERVICE__
}

class Kernel {
    enum State { NO_FIRMWARE, RUNNING, FAILED }
    static boolean shuttingDown;
    static java.util.function.Supplier<State> preparation;
    static boolean panelAnswers(File f) { return true; }
    static State boot(Context c, boolean safe) { return preparation.get(); }
    __KERNEL__
}

class Test {
    static final Context app = new Context();

    /** Android's main thread gets to the service that was asked for. */
    static void deliver() {
        if (!Context.pending) return;
        Context.pending = false;
        BackgroundService s = BackgroundService.running;
        (s != null ? s : new BackgroundService()).onStartCommand(new Intent(app, Test.class), 0, 1);
    }

    static void check(boolean ok, String what) { if (!ok) throw new AssertionError(what); }

    static void boot(boolean front, boolean early, Kernel.State result) {
        Context.front = front;
        Kernel.preparation = () -> {
            if (early) deliver();
            Context.front = false;  // the user has gone elsewhere
            if (result == null) throw new IllegalStateException("boot");
            return result;
        };
        try {
            check(Kernel.boot(app) == result, "the boot's result was lost");
        } catch (IllegalStateException e) {
            check(result == null, "unexpected " + e);
        }
        deliver();
        check(!Context.crashed, "the service ended before startForeground");
    }

    public static void main(String[] args) {
        for (boolean early : new boolean[] {true, false}) {
            boot(true, early, Kernel.State.RUNNING);
            check(Context.foreground, "the user left during the boot, and nothing keeps iOS running");
            boot(false, early, Kernel.State.RUNNING);
            check(Context.foreground, "a boot in the background lost the service it had");
            for (Kernel.State bad : new Kernel.State[] {Kernel.State.FAILED, Kernel.State.NO_FIRMWARE, null}) {
                boot(true, early, bad);
                check(!Context.foreground, "the service outlived a boot that ended with " + bad);
            }
        }
        boot(false, true, Kernel.State.RUNNING);
        check(!Context.foreground && Log.warnings == 1, "a refused service was not reported");

        Kernel.shuttingDown = true;
        boot(true, true, Kernel.State.FAILED);
        check(!Context.foreground, "a service while all shuts down");

        // The system ends just as Android starts the service.
        Context.front = true;
        BackgroundService.start(app);
        BackgroundService.showing = BackgroundService::stop;
        deliver();
        check(!Context.crashed, "stop() ended the service before startForeground");
        check(!Context.foreground, "a stopped service went on");
        System.out.println("keep running OK");
    }
}
"""


ANDROID = {
    "android/content/ComponentName.java": """package android.content;
        public class ComponentName {
            final Class<?> name;
            public ComponentName(Object context, Class<?> name) { this.name = name; }
            @Override public boolean equals(Object o) { return o instanceof ComponentName && ((ComponentName) o).name == name; }
        }""",
    "android/content/Intent.java": """package android.content;
        public class Intent {
            final ComponentName component;
            public Intent(Object context, Class<?> name) { component = new ComponentName(context, name); }
            public ComponentName getComponent() { return component; }
            public int getIntExtra(String key, int none) { return none; }
        }""",
    "android/app/ActivityManager.java": """package android.app;
        public class ActivityManager {
            public static final java.util.List<AppTask> tasks = new java.util.concurrent.CopyOnWriteArrayList<>();
            public java.util.List<AppTask> getAppTasks() { return tasks; }
            public static class AppTask {
                final TaskInfo info = new TaskInfo();
                public AppTask(android.content.Intent base) { info.baseIntent = base; }
                public TaskInfo getTaskInfo() { return info; }
            }
            public static class TaskInfo { public android.content.Intent baseIntent; }
        }""",
    "android/widget/Toast.java": """package android.widget;
        public class Toast {
            public static final int LENGTH_LONG = 1;
            public static int shown;
            public static Toast makeText(Object context, String text, int length) { return new Toast(); }
            public void show() { shown++; }
        }""",
}

SWIPED = r"""
import android.app.ActivityManager;
import android.content.Intent;
import java.io.File;
import java.io.IOException;
import java.util.concurrent.atomic.AtomicInteger;

class Prefs {
    static boolean stopOnRemove;
    boolean getBoolean(String key, boolean none) { return stopOnRemove; }
}
class R { static class string { static int safe_setup, settings_device_busy, gpu_required, gpu_required_android, safe_failed; } }
class Context {
    static final int MODE_PRIVATE = 0;
    static volatile boolean pending;
    void startForegroundService(Intent i) { pending = true; }
    Context getApplicationContext() { return this; }
    Prefs getSharedPreferences(String name, int mode) { return new Prefs(); }
    <T> T getSystemService(Class<T> c) { return c.cast(new ActivityManager()); }
    String getString(int id) { return ""; }
    File getFilesDir() { return new File("."); }
}
class Log {
    static void w(String tag, String what, Throwable t) { throw new AssertionError(what, t); }
    static void i(String tag, String what) {}
}
enum Device {
    PHONE;
    static Device current(Context c) { return PHONE; }
    static void select(Context c, Device d) {}
    File home(Context c) { return new File("."); }
}
class InstallJobs { static volatile boolean busy; InstallJobs(File home) {} boolean guestBusy() { return busy; } }
class Installer { static volatile boolean busy; static boolean busy() { return busy; } static int busyMessage() { return 0; } }
class DownloadService { static volatile boolean running; static boolean running() { return running; } }
class Setup { static boolean needed(Context c) { return false; } }
class Gpu {
    enum Probe {
        WORKS, REFUSED;
        boolean cpuRendering() { return this == REFUSED; }
        int message(Device d, boolean b) { return 0; }
    }
    static Probe result;
    static boolean cpuAllowed(Context c, File home) { return false; }
    static boolean supportsHost() { return true; }
    static Probe probe(Context c) { Test.at("probe"); return result; }
}
class WifiLink { static void stop() {} }
class ExitReport { static void finish() {} }
class NativeStopwatch { static void stop() {} }
class WatchActivity {
    static final boolean companion = false;
    static class KeepAlive {}
    static boolean available(Context c) { return true; }
    static void retire(Context c) { Test.at("end"); }
    static <T> T locked(Context c, java.util.function.Supplier<T> action) { return action.get(); }
}
class MainActivity {
    static void onStart() { __OPENED__ }
}
class SettingsActivity extends Context {
    static Runnable worker, posted;
    static int reopened;
    boolean startingSafe, deleting;
    boolean isDestroyed() { return false; }
    boolean isFinishing() { return false; }
    void runOnUiThread(Runnable r) { posted = r; }
    void reopenMainActivityAfterRestart() { reopened++; Test.open(); }
    /** Its thread, which the test runs when its turn comes. */
    static class Thread {
        Thread(Runnable r, String name) { worker = r; }
        void start() {}
    }
    /** OK to safe mode, on the main thread. */
    void ok() { __OK__ }
}

class BackgroundService extends Context {
    static final String KEY = "key", STOP_ON_REMOVE = "stop";
    static final int START_NOT_STICKY = 2;
    static volatile BackgroundService running;
    static volatile boolean wanted;
    __COUNTERS__
    void tap(int key) {}
    void stopSelf(int id) { stopSelf(); }
    void stopSelf() { if (running == this) running = null; }
    void show() {}
    __SERVICE__
}

class Kernel {
    enum State { NO_FIRMWARE, RUNNING, FAILED, SWIPED_AWAY }
    enum End { HALT, RESTART, UNKNOWN }
    interface EndListener { void onEnd(boolean restart); }
    static final String TAG = "test";
    static final Object bootLock = new Object();
    static boolean shuttingDown;
    static volatile int generation;
    static volatile EndListener onEnd;
    static Object stats;
    static Process process;
    static String activeMacPanelSpec;
    static volatile boolean iOS, safeMode;  // it runs, and how

    static boolean hasFirmware(Context c) { return true; }
    static File home(Context c) { return new File("."); }
    static boolean panelAnswers(Context c) { return iOS; }
    static boolean panelAnswers(File f) { return iOS; }
    static void awaitPanelGone(Context c) { Test.check(!iOS, "iOS was not ended"); Test.at("gone"); }
    static void saveMacPanelSpec(Context c, String spec) {}
    static void closeVideo() {}
    static void killAll() { iOS = false; }
    static void powerOff(Context c, boolean companion) { Test.at("end"); iOS = false; stats = null; }
    static End takeEnd(File marker, int status) { return End.RESTART; }
    static void offline(Context c) { switchTo(c, Device.PHONE); }
    static void restartsItself(Context c) { guestEnded(c, null, new File("none"), generation); }

    /** The order of the real one: what an earlier boot left goes, the boot gets its number, the preparation follows. */
    static State boot(Context c, boolean safe) {
        if (iOS) return State.RUNNING;
        Test.at("clean-up");
        synchronized (bootLock) { ++generation; }
        stats = new Object();
        Test.at("preparation");
        iOS = true;
        safeMode = safe;
        return State.RUNNING;
    }
    __KERNEL__
}

class Test {
    static final Context app = new Context();
    static final Intent panel = new Intent(app, MainActivity.class);
    static String step;  // where the user acts
    static Runnable user;
    static boolean unheard;  // Android had no service to tell of the swipe

    static void check(boolean ok, String what) { if (!ok) throw new AssertionError(what); }

    /** Runs on Android's main thread, which may not wait for the boot that goes on meanwhile. */
    static void onMain(Runnable r) {
        Throwable[] failed = {null};
        Thread t = new Thread(r, "main thread");
        t.setUncaughtExceptionHandler((thread, e) -> failed[0] = e);
        t.start();
        try { t.join(10000); } catch (InterruptedException e) { throw new AssertionError(e); }
        check(!t.isAlive(), "the main thread waits for a boot");
        if (failed[0] != null) throw new AssertionError(failed[0]);
    }

    /** Android starts the service that was asked for. */
    static void deliver() {
        if (!Context.pending) return;
        Context.pending = false;
        BackgroundService s = BackgroundService.running;
        (s != null ? s : new BackgroundService()).onStartCommand(panel, 0, 1);
    }

    static void at(String now) {
        if (!now.equals(step)) return;
        step = null;
        onMain(() -> { deliver(); user.run(); });
    }

    static void swipe() {
        ActivityManager.tasks.clear();
        BackgroundService s = BackgroundService.running;
        unheard = s == null;
        if (s != null) s.onTaskRemoved(panel);
    }

    static void open() {
        MainActivity.onStart();
        ActivityManager.tasks.add(new ActivityManager.AppTask(panel));
    }

    interface Start { void run() throws IOException; }

    /** The user does `what` at `when` of `start`. Returns whether iOS runs in the end. */
    static boolean after(Start start, String when, Runnable what) throws Exception {
        step = when;
        user = what;
        start.run();
        check(step == null, "never came to: " + when);
        onMain(Test::deliver);
        removed();
        return Kernel.iOS;
    }

    /** The thread of a swipe is done. */
    static void removed() {
        for (Thread t : Thread.getAllStackTraces().keySet()) if (t.getName().equals("removed-panel")) {
            try { t.join(10000); } catch (InterruptedException e) { throw new AssertionError(e); }
            check(!t.isAlive(), "a swipe's thread hangs");
        }
    }

    /** A tap on OK. Returns what Settings' own thread then does. */
    static Start safe() {
        onMain(() -> new SettingsActivity().ok());
        return SettingsActivity.worker::run;
    }

    /** Settings hears of its safe mode. A panel it opens boots, as MainActivity's thread does. */
    static void callback() {
        int before = SettingsActivity.reopened;
        onMain(SettingsActivity.posted);
        if (SettingsActivity.reopened > before) Kernel.boot(app);
    }

    static void refused(Start start) throws IOException {
        start.run();
        callback();
        check(android.widget.Toast.shown == 1, "Settings does not say that safe mode was refused");
    }

    static String now() {
        return (!Kernel.iOS ? "off" : Kernel.safeMode ? "safe" : "normal") + (SettingsActivity.reopened > 0 ? ", reopened" : "")
                + (android.widget.Toast.shown > 0 ? ", failed" : "");
    }

    static final StringBuilder orders = new StringBuilder();

    static void order(String what, String expected) {
        if (!now().equals(expected)) orders.append("\n").append(what).append(": ").append(now()).append(", not ").append(expected);
    }

    /** Every order of swipe, request, lock and callback. A swipe's thread and Settings' both want Kernel.class. */
    static void orders() throws Exception {
        Prefs.stopOnRemove = true;
        fresh(true);
        Start go = safe();
        onMain(Test::swipe); removed(); go.run(); callback();
        order("safe mode, the swipe's thread first", "off");

        fresh(true);
        go = safe();
        synchronized (Kernel.class) { onMain(Test::swipe); go.run(); onMain(Test::deliver); }
        removed(); callback();
        order("safe mode, Settings' thread first", "off");

        fresh(true);
        go = safe();
        synchronized (Kernel.class) { onMain(Test::swipe); go.run(); onMain(Test::deliver); callback(); }
        removed();
        order("safe mode, Settings hears of it before the swipe's thread is done", "off");

        fresh(true);
        safe().run(); onMain(Test::deliver); onMain(Test::swipe); removed(); callback();
        order("safe mode runs, swiped away before Settings hears of it", "off");

        fresh(true);
        safe().run(); onMain(Test::deliver); callback(); onMain(Test::swipe); removed();
        order("safe mode, its new panel swiped away", "off, reopened");

        fresh(true);
        onMain(Test::swipe); removed(); safe().run(); callback();
        order("a swipe, then safe mode", "safe, reopened");

        fresh(true);
        go = safe();
        synchronized (Kernel.class) { onMain(Test::swipe); BackgroundService.stop(); Kernel.iOS = false; }
        removed(); go.run(); callback();
        order("safe mode waits for a boot that fails, and is swiped away", "off");

        // The panel is opened again: safe mode goes on, and the panel shows it.
        for (boolean first : new boolean[] {true, false}) {
            fresh(true);
            go = safe();
            if (first) { onMain(Test::swipe); removed(); onMain(Test::open); }
            else synchronized (Kernel.class) { onMain(Test::swipe); onMain(Test::open); }
            removed(); go.run(); callback();
            order("safe mode, swiped away and opened again" + (first ? " after iOS ended" : ""), "safe, reopened");
        }

        // The swipe ends nothing: safe mode goes on, in the background as the panel was swiped away.
        Runnable[] busy = {() -> DownloadService.running = true, () -> Installer.busy = true,
                () -> InstallJobs.busy = true, () -> Prefs.stopOnRemove = false};
        for (int i = 0; i < busy.length; i++) {
            fresh(true);
            go = safe();
            synchronized (Kernel.class) { onMain(Test::swipe); busy[i].run(); }
            removed(); idle(); go.run(); callback();
            order("safe mode, a swipe that ends nothing (" + i + ")", "safe");
        }
        Prefs.stopOnRemove = false;
        fresh(true);
        go = safe();
        onMain(Test::swipe); removed(); go.run(); callback();
        order("safe mode, swiped away with the setting off", "safe, reopened");

        // Only safe mode is held back. Any other boot starts iOS, whatever was swiped away before.
        Prefs.stopOnRemove = true;
        for (int i = 0; i < 5; i++) {
            fresh(true);
            onMain(Test::swipe); removed();
            order("swiped away, time " + i, "off");
            onMain(Test::open); Kernel.boot(app);
            order("opened again, time " + i, "normal");
        }
        fresh(true);
        go = safe();
        onMain(Test::swipe); removed(); go.run(); callback(); onMain(Test::open); Kernel.boot(app);
        order("the panel opened after a safe mode that was held back", "normal");
        fresh(true);
        onMain(Test::swipe); removed(); Kernel.boot(app);
        order("the panel, swiped away before its boot has the lock", "normal");
        fresh(true);
        onMain(Test::swipe); removed(); Kernel.restartPhone(app);
        order("a restart from the menu, swiped away before it has the lock", "normal");
        // The panel of an iOS from an earlier app process no longer answers as it restarts itself.
        fresh(true);
        synchronized (Kernel.class) { Kernel.iOS = false; }
        onMain(Test::swipe); removed(); Kernel.restartsItself(app);
        order("iOS restarts itself, swiped away before Kernel sees it", "normal");
        check(BackgroundService.wanted, "iOS restarted without its service");
        check(orders.length() == 0, orders.toString());
    }

    static void idle() {
        DownloadService.running = Installer.busy = InstallJobs.busy = false;
        Prefs.stopOnRemove = true;
    }

    /** iOS is off, or runs with its service, and the panel is on the screen. */
    static void fresh(boolean running) {
        BackgroundService.stop();
        Kernel.iOS = running;
        Kernel.safeMode = false;
        SettingsActivity.reopened = android.widget.Toast.shown = 0;
        Kernel.stats = null;
        Gpu.result = Gpu.Probe.WORKS;
        ActivityManager.tasks.clear();
        onMain(() -> { open(); if (running) { BackgroundService.start(app); deliver(); } });
    }

    public static void main(String[] args) throws Exception {
        Start first = () -> Kernel.boot(app);
        Start itself = () -> Kernel.restartsItself(app);
        Start menu = () -> Kernel.restartPhone(app);
        Start safe = () -> safe().run();
        Object[][] starts = {{"a boot", first, false}, {"iOS's own restart", itself, true},
                {"a restart from the menu", menu, true}, {"safe mode", safe, true}};
        StringBuilder wrong = new StringBuilder();
        for (Object[] s : starts) for (String when : new String[] {"probe", "end", "gone", "clean-up", "preparation"}) {
            if (s[1] == first && (when.equals("end") || when.equals("gone")) || s[1] != safe && when.equals("probe")) continue;
            // From the end of the old iOS to the new boot these two have no service. Not covered.
            boolean noService = when.equals("gone") && (s[1] == menu || s[1] == safe);
            for (boolean stop : new boolean[] {true, false}) {
                Prefs.stopOnRemove = stop;
                fresh((boolean) s[2]);
                boolean iOS = after((Start) s[1], when, Test::swipe);
                check(unheard == noService, s[0] + ", at its " + when + (unheard ? ": no service" : ": a service, so test it"));
                if (!noService && iOS == stop)
                    wrong.append("\n").append(s[0]).append(", swiped away at its ").append(when)
                            .append(stop ? ": iOS stays" : ": iOS ended with the setting off");
            }
        }
        check(wrong.length() == 0, wrong.toString());

        // An old swipe, and what the user has asked for since. The list of tasks may not show it yet.
        Prefs.stopOnRemove = true;
        for (String when : new String[] {"clean-up", "preparation"}) {
            fresh(false);
            check(after(first, when, () -> { swipe(); MainActivity.onStart(); }), "a swipe ended an iOS opened after it");
            fresh(false);
            check(after(first, when, () -> { swipe(); open(); }), "a swipe ended an iOS that is on the screen");
        }
        fresh(true);
        check(after(() -> { synchronized (Kernel.class) { at("before"); safe.run(); } }, "before", Test::swipe),
                "a swipe ended the safe mode asked for after it");
        fresh(true);
        check(!after(() -> { Start go = safe(); synchronized (Kernel.class) { at("wait"); go.run(); } }, "wait", Test::swipe),
                "a swipe while safe mode waits for a boot was lost");

        // Safe mode is refused, and what ran goes on: until it is swiped away, before or after the request.
        fresh(true);
        Gpu.result = Gpu.Probe.REFUSED;
        check(after(() -> refused(safe), "probe", () -> {}), "a refused safe mode ended iOS");
        fresh(true);
        Gpu.result = Gpu.Probe.REFUSED;
        check(!after(() -> refused(safe), "probe", Test::swipe), "a swipe was lost with a refused safe mode");
        fresh(true);
        Gpu.result = Gpu.Probe.REFUSED;
        check(!after(() -> { synchronized (Kernel.class) { at("before"); refused(safe); } }, "before", Test::swipe),
                "a refused safe mode made an earlier swipe void");
        orders();
        System.out.println("swiped away OK");
    }
}
"""


class KeepRunningTest(unittest.TestCase):
    @unittest.skipUnless(shutil.which("javac") and shutil.which("java"), "requires JDK")
    def test_left_during_a_boot(self):
        service = blocks("BackgroundService.java", "static void start(Context c)", "static void stop()",
                         "public int onStartCommand(")
        kernel = blocks("Kernel.java", "static synchronized State boot(Context c)",
                        "private static State keptRunning(", "private static State startOrReconnect(")
        with tempfile.TemporaryDirectory() as d:
            source = TEST.replace("__SERVICE__", service).replace("__KERNEL__", kernel)
            (Path(d) / "Test.java").write_text(source, encoding="utf-8")
            subprocess.run(["javac", "-encoding", "UTF-8", "-d", d, "Test.java"], cwd=d, check=True, timeout=60)
            result = subprocess.run(["java", "-cp", d, "Test"], capture_output=True, text=True, timeout=60)
            self.assertEqual(result.returncode, 0, result.stderr)
            self.assertIn("keep running OK", result.stdout)

    @unittest.skipUnless(shutil.which("javac") and shutil.which("java"), "requires JDK")
    def test_swiped_away_during_a_boot(self):
        """With "Shut down iOS on swipe" a swipe counts whenever the service runs, and only for what was open.

        Android tells nobody of a swipe while no service runs. A restart from the menu and safe mode have
        such a moment, from the end of the old iOS to the new boot: it is not covered."""
        service = blocks("BackgroundService.java", "static void start(Context c)", "static void stop()",
                         "public int onStartCommand(", "public void onTaskRemoved(", "static void opened(", "static int ask()",
                         "static boolean swipedSince(", "static boolean swipedAway(")
        kernel = blocks("Kernel.java", "static synchronized State boot(Context c)",
                        "private static State keptRunning(", "private static State startOrReconnect(",
                        "static synchronized State safeBoot(", "static int generation()", "static synchronized void switchTo(",
                        "private static void switchLocked(",
                        "static synchronized void restartPhone(", "private static synchronized boolean guestEnded(",
                        "static synchronized void shutdown(", "static synchronized void restart(")

        shown = "\n".join(line for line in blocks("MainActivity.java", "protected void onStart()").splitlines()
                          if "BackgroundService.opened(" in line)
        safe_start = blocks("SettingsActivity.java", "private void safeStart()")
        ok = block(safe_start, "setPositiveButton(")
        counters = "\n".join(re.findall(r"^    private (static (?:final )?\w+ (?:openings|current|swiped|ended)\b[^;]*;)",
                                         (PANEL / "BackgroundService.java").read_text(encoding="utf-8"), re.M))
        ok = ok[ok.index("{") + 1:-1].replace("android.content.Context", "Context")
        with tempfile.TemporaryDirectory() as d:
            files = dict(ANDROID)
            files["Test.java"] = (SWIPED.replace("__SERVICE__", service).replace("__KERNEL__", kernel)
                                  .replace("__OPENED__", shown).replace("__OK__", ok)
                                  .replace("__COUNTERS__", counters))
            for name, text in files.items():
                path = Path(d) / name
                path.parent.mkdir(parents=True, exist_ok=True)
                path.write_text(text, encoding="utf-8")
            subprocess.run(["javac", "-encoding", "UTF-8", "-d", d, *files], cwd=d, check=True, timeout=60)
            result = subprocess.run(["java", "-cp", d, "Test"], capture_output=True, text=True, timeout=60)
            self.assertEqual(result.returncode, 0, result.stderr)
            self.assertIn("swiped away OK", result.stdout)


if __name__ == "__main__":
    unittest.main()
