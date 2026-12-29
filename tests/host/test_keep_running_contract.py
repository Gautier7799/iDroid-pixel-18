# SPDX-License-Identifier: GPL-3.0-or-later
"""iOS outlives the app on screen only because a foreground service holds the process.

Upstream started that service from the Activity once the boot had returned, so a boot long enough
for the user to go elsewhere ended with no service at all (Android refuses one to an app off the
screen): the process was ended and the next visit booted iOS again. This tree is a fork whose
Kernel, Activity and service have diverged since, so the port is pinned here - by the order of the
statements in the sources, as the harness upstream added compiles their blocks.
"""

import re
import unittest
from pathlib import Path

APP = Path(__file__).resolve().parents[2] / "app/src/dev/gautier7799/pixdroid"


def source(name):
    return (APP / name).read_text(encoding="utf-8")


def body(text, signature):
    start = text.index(signature)
    end = text.index("{", start) + 1
    depth = 1
    while depth:
        depth += (text[end] == "{") - (text[end] == "}")
        end += 1
    return text[start:end]


class KeepRunningTest(unittest.TestCase):
    def test_the_service_starts_before_the_boot_and_ends_with_a_failed_one(self):
        kernel = source("Kernel.java")
        boot = body(kernel, "static synchronized State boot(Context c)")
        self.assertIn("keptRunning(c, () -> startOrReconnect(c))", boot)
        self.assertNotIn("BackgroundService", boot)  # the service is the helper's, not boot's own

        kept = body(kernel, "private static State keptRunning(Context c,")
        start = kept.index("BackgroundService.start(c)")
        call = kept.index("state = boot.get()")
        stop = kept.index("if (state != State.RUNNING) BackgroundService.stop()")
        self.assertLess(start, call, "the service is asked for before the boot, while the app is on screen")
        self.assertLess(call, stop)
        # A stopped service that never reached startForeground ends the app: only a failed boot stops it.
        self.assertIn("finally", kept)

    def test_a_restart_of_ios_keeps_the_service(self):
        kernel = source("Kernel.java")
        ended = body(kernel, "private static synchronized int guestEnded(")
        restart = ended.index("if (restart) {")
        branch = ended[restart:ended.index("} else shutdown();")]
        self.assertIn("powerOff();", branch)
        self.assertNotIn("shutdown();", branch,
                         "a guest that restarts is booted in the background, where Android refuses a new service")
        self.assertIn("} else shutdown();", ended)
        self.assertIn("BackgroundService.stop();", body(kernel, "static synchronized void shutdown()"))

    def test_a_stop_before_start_foreground_is_impossible(self):
        service = source("BackgroundService.java")
        command = body(service, "public int onStartCommand(")
        self.assertLess(command.index("startForeground(NOTIFICATION, n)"), command.index("running = this"),
                        "Android ends an app whose service stops before startForeground")

    def test_the_activity_no_longer_starts_the_service(self):
        activity = source("MainActivity.java")
        self.assertNotIn("BackgroundService.start(", activity)
        # It does count the openings: a swipe away ends the iOS of the opening before it, also one
        # that is still starting.
        self.assertIn("BackgroundService.opened(BackgroundService.ask())", body(activity, "protected void onStart()"))

    def test_a_swipe_is_told_of_while_the_service_runs(self):
        service = source("BackgroundService.java")
        removed = body(service, "public void onTaskRemoved(")
        self.assertIn("int opening = swiped = openings", removed)
        self.assertIn("if (!wanted || current.get() > opening) return;", removed)
        self.assertIn("ended = Math.max(ended, opening)", removed)
        # The boot's own number moves on while iOS starts or restarts: a swipe is not that.
        self.assertNotIn("Kernel.generation()", removed)

    def test_safe_mode_refuses_to_start_what_was_swiped_away(self):
        kernel = source("Kernel.java")
        safe = body(kernel, "static synchronized State safeBoot(Context c, int asked)")
        self.assertLess(safe.index("BackgroundService.swipedAway(asked)"), safe.index("Setup.needed(c)"),
                        "the swipe is honoured before the long preparation")
        self.assertIn("return State.SWIPED_AWAY", safe)
        self.assertIn("SWIPED_AWAY", re.search(r"enum State \{[^}]*\}", kernel).group())

        settings = source("SettingsActivity.java")
        self.assertIn("Kernel.safeBoot(app, asked)", settings)
        self.assertIn("state != Kernel.State.SWIPED_AWAY", settings,
                      "a safe mode swiped away is not an error to show")
        self.assertIn("BackgroundService.swipedSince(asked)", settings,
                      "and the panel stays away: opening it would boot a normal iOS")


if __name__ == "__main__":
    unittest.main()
