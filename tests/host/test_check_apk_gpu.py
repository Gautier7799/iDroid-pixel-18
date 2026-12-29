# SPDX-License-Identifier: GPL-3.0-or-later
"""Tests scripts/check-apk-gpu.py: what a package carries, and what a build may ask of it."""

import importlib.util
import os
import subprocess
import sys
import tempfile
import unittest
import zipfile

HERE = os.path.dirname(os.path.abspath(__file__))
SCRIPT = os.path.join(HERE, "..", "..", "scripts", "check-apk-gpu.py")
_spec = importlib.util.spec_from_file_location("check_apk_gpu", SCRIPT)
check = importlib.util.module_from_spec(_spec)
_spec.loader.exec_module(check)

LIBS = "lib/arm64-v8a/"
HOST = [LIBS + p for p in check.HOST]
BUNDLE = [check.BUNDLE_PROGRAM, check.BUNDLE + "Info.plist"]
DRIVER = [check.DRIVER]


def package(path, *groups):
    with zipfile.ZipFile(path, "w") as apk:
        apk.writestr("AndroidManifest.xml", b"")
        for group in groups:
            for name in group:
                apk.writestr(name, b"x")


class ClassifyTest(unittest.TestCase):
    def test_complete(self):
        r = check.classify(["AndroidManifest.xml"] + HOST + BUNDLE + DRIVER)
        self.assertEqual(r["state"], "complete")
        self.assertEqual(r["problems"], [])
        self.assertTrue(check.judge(r, "gpu")[0])
        self.assertTrue(check.judge(r, "cpu")[0])

    def test_host_only_is_a_cpu_package_but_not_a_gpu_one(self):
        r = check.classify(HOST + DRIVER)
        self.assertEqual(r["state"], "host-only")
        self.assertFalse(check.judge(r, "gpu")[0])
        self.assertTrue(check.judge(r, "cpu")[0])

    def test_none(self):
        r = check.classify(["AndroidManifest.xml"])
        self.assertEqual(r["state"], "none")
        self.assertFalse(check.judge(r, "gpu")[0])
        self.assertTrue(check.judge(r, "cpu")[0])

    def test_half_a_host_fails_even_a_cpu_build(self):
        r = check.classify(HOST[:2] + ["AndroidManifest.xml"])
        self.assertEqual(r["state"], "partial-host")
        self.assertIn("half there", r["problems"][0])
        self.assertFalse(check.judge(r, "gpu")[0])
        self.assertFalse(check.judge(r, "cpu")[0])

    def test_bundle_without_host_fails(self):
        r = check.classify(BUNDLE)
        self.assertEqual(r["state"], "bundle-only")
        self.assertFalse(check.judge(r, "cpu")[0])

    def test_bundle_without_its_program_fails(self):
        r = check.classify(HOST + [check.BUNDLE + "Info.plist"])
        self.assertEqual(r["state"], "host-only")
        self.assertFalse(check.judge(r, "gpu")[0])
        self.assertFalse(check.judge(r, "cpu")[0])

    def test_adapter_without_host_fails(self):
        r = check.classify(DRIVER)
        self.assertFalse(check.judge(r, "cpu")[0])


class MainTest(unittest.TestCase):
    def run_main(self, path, expect):
        return subprocess.run([sys.executable, SCRIPT, "--apk", path, "--expect", expect],
                              capture_output=True, text=True).returncode

    def test_exit_codes(self):
        with tempfile.TemporaryDirectory() as tmp:
            complete = os.path.join(tmp, "complete.apk")
            package(complete, HOST, BUNDLE, DRIVER)
            self.assertEqual(self.run_main(complete, "gpu"), 0)
            self.assertEqual(self.run_main(complete, "cpu"), 0)

            host_only = os.path.join(tmp, "host-only.apk")
            package(host_only, HOST)
            self.assertEqual(self.run_main(host_only, "gpu"), 1)
            self.assertEqual(self.run_main(host_only, "cpu"), 0)

            broken = os.path.join(tmp, "broken.apk")
            package(broken, HOST[:1], BUNDLE)
            self.assertEqual(self.run_main(broken, "cpu"), 1)

            self.assertEqual(self.run_main(os.path.join(tmp, "absent.apk"), "gpu"), 1)


if __name__ == "__main__":
    unittest.main()
