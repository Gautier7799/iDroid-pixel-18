# SPDX-License-Identifier: GPL-3.0-or-later

"""The AICore memory gate refuses the feature on the numbers, not on a promise.

The measurement script talks to the phone through adb only, so a stand-in adb is the whole
boundary: what is under test is the script's own reading, its arithmetic and its verdict.
"""

import os
import pathlib
import stat
import subprocess
import tempfile
import unittest

ROOT = pathlib.Path(__file__).resolve().parents[2]
SCRIPT = ROOT / "scripts/measure-aicore-memory.sh"

ADB = """#!/bin/sh
# $1 shell, $2 dumpsys|cat
case "$2" in
dumpsys) read app aicore < "$FAKE_STATE"; echo "               TOTAL PSS:  $app            TOTAL RSS:" ;;
cat)     echo "MemAvailable:       1234567 kB" ;;
esac
"""


class AicoreMemoryTest(unittest.TestCase):
    def setUp(self):
        self.tmp = tempfile.TemporaryDirectory()
        d = pathlib.Path(self.tmp.name)
        self.state = d / "state"
        adb = d / "adb"
        adb.write_text(ADB)
        adb.chmod(adb.stat().st_mode | stat.S_IEXEC)
        self.env = dict(os.environ, PATH=f"{d}:{os.environ['PATH']}", FAKE_STATE=str(self.state),
                        OUT=str(d / "mem.csv"))

    def tearDown(self):
        self.tmp.cleanup()

    def run_script(self, *args):
        return subprocess.run(["sh", str(SCRIPT), *args], env=self.env, capture_output=True, text=True)

    def set_memory(self, app_kb, aicore_kb):
        self.state.write_text(f"{app_kb} {aicore_kb}\n")

    def start(self, app_kb, aicore_kb):
        self.set_memory(app_kb, aicore_kb)
        r = self.run_script("start")
        self.assertEqual(r.returncode, 0, r.stderr)

    def sample(self, stage, app_kb, aicore_kb):
        self.set_memory(app_kb, aicore_kb)
        r = self.run_script("sample", stage)
        self.assertEqual(r.returncode, 0, r.stderr)

    def test_a_request_that_is_given_back_passes(self):
        self.start(120 * 1024, 0)
        self.sample("load", 130 * 1024, 400 * 1024)
        for _ in range(5):
            self.sample("request", 130 * 1024, 400 * 1024)
        self.sample("after", 121 * 1024, 400 * 1024)
        r = self.run_script("report")
        self.assertEqual(r.returncode, 0, r.stdout + r.stderr)
        self.assertIn("PASS", r.stdout)
        self.assertIn("requests=5", r.stdout)

    def test_requests_that_accumulate_fail(self):
        self.start(120 * 1024, 0)
        self.sample("load", 130 * 1024, 400 * 1024)
        for n in range(10):
            self.sample("request", (130 + 5 * n) * 1024, 400 * 1024)
        self.sample("after", 130 * 1024, 400 * 1024)
        r = self.run_script("report")
        self.assertNotEqual(r.returncode, 0, r.stdout)
        self.assertIn("accumulates", r.stdout)

    def test_a_session_that_is_not_released_fails(self):
        self.start(120 * 1024, 0)
        self.sample("load", 130 * 1024, 400 * 1024)
        for _ in range(3):
            self.sample("request", 130 * 1024, 400 * 1024)
        self.sample("after", 320 * 1024, 400 * 1024)
        r = self.run_script("report")
        self.assertNotEqual(r.returncode, 0, r.stdout)
        self.assertIn("kept after the session", r.stdout)

    def test_a_run_with_no_request_fails(self):
        self.start(120 * 1024, 0)
        r = self.run_script("report")
        self.assertNotEqual(r.returncode, 0, r.stdout)
        self.assertIn("no request was sampled", r.stdout)

    def test_the_app_peak_is_held_to_the_cap(self):
        self.start(120 * 1024, 0)
        self.sample("load", 900 * 1024, 400 * 1024)
        self.sample("request", 900 * 1024, 400 * 1024)
        self.sample("after", 121 * 1024, 400 * 1024)
        r = self.run_script("report")
        self.assertNotEqual(r.returncode, 0, r.stdout)
        self.assertIn("peaked at", r.stdout)


if __name__ == "__main__":
    unittest.main()
