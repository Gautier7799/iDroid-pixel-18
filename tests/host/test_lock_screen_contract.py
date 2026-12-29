# SPDX-License-Identifier: GPL-3.0-or-later
"""The phone's lock screen follows the setting at every boot, not only in the volume fwprep made.

`GuestLockScreen.apply` had no caller in the app: `fwprep install -lockscreen` decided the volume
once, so a system installed before the setting existed kept SBDontLockEver and never showed the
firmware's own lock screen. These pin the two call sites, and the test that exercises the file.
"""

from pathlib import Path
import unittest

PANEL = Path(__file__).resolve().parents[2] / "app/src/dev/gautier7799/pixdroid"
TEST_YML = Path(__file__).resolve().parents[2] / ".github/workflows/test.yml"


class LockScreenContractTest(unittest.TestCase):
    def test_every_boot_applies_the_setting(self):
        kernel = (PANEL / "Kernel.java").read_text(encoding="utf-8")
        self.assertIn("GuestLockScreen.apply(root, panelPrefs.getBoolean(GuestLockScreen.ENABLED, true))",
                      kernel)

    def test_the_install_writes_it_into_a_new_volume(self):
        install = (PANEL / "FirmwareInstall.java").read_text(encoding="utf-8")
        self.assertIn('add("-lockscreen")', install)
        self.assertIn("GuestLockScreen.ENABLED", install)

    def test_both_directions_are_the_same_key(self):
        screen = (PANEL / "GuestLockScreen.java").read_text(encoding="utf-8")
        self.assertIn('static final String ENABLED = "iphone_lock_screen"', screen)
        self.assertIn('static final String KEY = "SBDontLockEver"', screen)

    def test_the_test_itself_runs_in_ci(self):
        workflow = TEST_YML.read_text(encoding="utf-8")
        self.assertIn("tests/host/GuestLockScreenTest.java", workflow)
        self.assertIn("GuestLockScreenTest;", workflow)


if __name__ == "__main__":
    unittest.main()
