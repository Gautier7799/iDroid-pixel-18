# SPDX-License-Identifier: GPL-3.0-or-later

"""The bridge is started, stopped and answered: three things a status bar hides when they fail.

TelephonyLink opens the socket idroid-telephonyd asks on, CellStatusMonitor answers in it, and
both have to be started while iOS is in front and stopped when it is not. None of that is
visible when it is missing - the phone simply shows nothing - so it is read from the sources.
"""

import re
import unittest
from pathlib import Path

ROOT = Path(__file__).resolve().parents[2]
APP = ROOT / "app/src/dev/gautier7799/pixdroid"
ACTIVITY = (APP / "MainActivity.java").read_text()
MONITOR = (APP / "CellStatusMonitor.java").read_text()
LINK = (APP / "TelephonyLink.java").read_text()
MANIFEST = (ROOT / "app/AndroidManifest.xml").read_text()


class TelephonyWiringTest(unittest.TestCase):
    def test_the_activity_starts_the_socket_and_its_answerer_together(self):
        for call in ("TelephonyLink.start(this)", "CellStatusMonitor.start(this)"):
            self.assertEqual(ACTIVITY.count(call), 1, f"{call} is not started exactly once")
        start = ACTIVITY.index("TelephonyLink.start(this)")
        window = ACTIVITY[max(0, start - 400):start]
        self.assertIn("Device.current(this).ios()", window,
                      "the bridge is started without the guest in front")

    def test_the_activity_stops_what_it_started(self):
        for call in ("TelephonyLink.stop()", "CellStatusMonitor.stop()"):
            self.assertEqual(ACTIVITY.count(call), 1, f"{call} is not stopped exactly once")
        on_stop = ACTIVITY[ACTIVITY.index("protected void onStop()"):
                           ACTIVITY.index("protected void onDestroy()")]
        self.assertIn("TelephonyLink.stop()", on_stop)
        self.assertIn("CellStatusMonitor.stop()", on_stop)

    def test_the_old_path_is_kept_beside_the_new_one(self):
        """Dropping the file path before the socket is proven would lose what works today."""
        self.assertIn("TelephonyStatusLink.start(this)", ACTIVITY)
        self.assertIn("TelephonyStatusLink.stop()", ACTIVITY)

    def test_the_monitor_answers_on_the_link_s_status_domain(self):
        self.assertIn("implements TelephonyLink.FrameHandler", MONITOR)
        self.assertIn("TelephonyLink.registerHandler(TelephonyLink.DOMAIN_STATUS, this)", MONITOR)
        self.assertIn("TelephonyLink.registerHandler(TelephonyLink.DOMAIN_STATUS, null)", MONITOR)

    def test_the_domain_the_monitor_answers_is_the_one_the_link_sends(self):
        for name in ("DOMAIN_STATUS",):
            self.assertIn(name, LINK, f"{name} is not a frame type the link knows")

    def test_the_permission_the_readings_need_is_asked_and_declared(self):
        self.assertIn("android.permission.READ_PHONE_STATE", MANIFEST)
        self.assertIn("TelephonyStatusLink.ask(this)", ACTIVITY)
        self.assertIn("READ_PHONE_STATE", MONITOR)

    def test_a_permission_answer_refreshes_the_new_path_too(self):
        answer = ACTIVITY[ACTIVITY.index("onRequestPermissionsResult"):]
        answer = answer[:answer.index("else if (request == SmsLink.REQUEST)")]
        self.assertIn("CellStatusMonitor.refresh()", answer,
                      "a granted permission does not reach the readings the guest asks for")


if __name__ == "__main__":
    unittest.main()
