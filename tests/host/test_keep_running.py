# SPDX-License-Identifier: GPL-3.0-or-later
"""Boot with the app's own code around it, leave while it prepares, and see what becomes of the background service."""

from pathlib import Path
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


if __name__ == "__main__":
    unittest.main()
