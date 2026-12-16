# SPDX-License-Identifier: GPL-3.0-or-later
"""Tests scripts/gpu-bundle-provenance.py: which commit a bundle came from, and what it proves."""

import importlib.util
import io
import json
import os
import tempfile
import unittest
import zipfile

HERE = os.path.dirname(os.path.abspath(__file__))
SCRIPT = os.path.join(HERE, "..", "..", "scripts", "gpu-bundle-provenance.py")
_spec = importlib.util.spec_from_file_location("gpu_bundle_provenance", SCRIPT)
prov = importlib.util.module_from_spec(_spec)
_spec.loader.exec_module(prov)

SHA_A = "a" * 40
SHA_B = "b" * 40
ENV = {"GITHUB_RUN_ID": "42", "GITHUB_RUN_ATTEMPT": "1", "GITHUB_WORKFLOW": "APK (Linux)",
       "GITHUB_REPOSITORY": "o/r", "XCODE_VERSION": "26.6", "IOS_SDK": "26.5",
       "SOURCES_LOCK_SHA256": "c" * 64}


class Bundle:
    """A bundle on disk, with what its program holds."""

    def __init__(self, root, program=b"program", wire="3", info=True):
        self.path = os.path.join(root, "reims-graphics.bundle")
        os.makedirs(self.path, exist_ok=True)
        if program is not None:
            with open(os.path.join(self.path, "reims-graphics"), "wb") as f:
                f.write(program)
        if wire is not None:
            open(os.path.join(self.path, "wire-version-" + wire), "wb").close()
        if info:
            with open(os.path.join(self.path, "Info.plist"), "wb") as f:
                f.write(b"plist")


class MakeTest(unittest.TestCase):
    def test_records_the_program_and_where_it_was_made(self):
        with tempfile.TemporaryDirectory() as d:
            b = Bundle(d)
            record, why = prov.make(b.path, SHA_A, os.path.join(d, "p.json"), ENV)
            self.assertIsNone(why)
            self.assertEqual(record["head_sha"], SHA_A)
            self.assertEqual(record["run_id"], "42")
            self.assertEqual(record["bundle"]["size"], len(b"program"))
            self.assertEqual(record["bundle"]["sha256"], prov.sha256_file(
                os.path.join(b.path, "reims-graphics")))
            self.assertEqual(record["bundle"]["wire_version"], "3")
            self.assertEqual(record["toolchain"], {"xcode": "26.6", "ios_sdk": "26.5"})
            self.assertIn("reims-graphics", record["bundle"]["files"])

    def test_a_bundle_without_its_program_is_refused(self):
        with tempfile.TemporaryDirectory() as d:
            b = Bundle(d, program=None)
            record, why = prov.make(b.path, SHA_A, os.path.join(d, "p.json"), ENV)
            self.assertIsNone(record)
            self.assertIn("reims-graphics", why)

    def test_a_bundle_without_a_wire_version_is_refused(self):
        with tempfile.TemporaryDirectory() as d:
            b = Bundle(d, wire=None)
            record, why = prov.make(b.path, SHA_A, os.path.join(d, "p.json"), ENV)
            self.assertIsNone(record)
            self.assertIn("wire-version", why)


class VerifyTest(unittest.TestCase):
    def record(self, d, program=b"program", head=SHA_A):
        b = Bundle(d, program=program)
        record, _ = prov.make(b.path, head, os.path.join(d, "p.json"), ENV)
        return b, record

    def test_the_same_bundle_from_the_same_commit_passes(self):
        with tempfile.TemporaryDirectory() as d:
            b, record = self.record(d)
            self.assertEqual(prov.check_bundle(b.path, record, SHA_A), [])

    def test_another_commit_fails(self):
        with tempfile.TemporaryDirectory() as d:
            b, record = self.record(d)
            problems = prov.check_bundle(b.path, record, SHA_B)
            self.assertTrue(problems)
            self.assertIn("not from " + SHA_B, problems[0])

    def test_another_program_fails(self):
        with tempfile.TemporaryDirectory() as d:
            b, record = self.record(d)
            with open(os.path.join(b.path, "reims-graphics"), "wb") as f:
                f.write(b"another")
            problems = prov.check_bundle(b.path, record, SHA_A)
            self.assertTrue(any("hashes to" in p for p in problems))

    def test_a_bundle_that_lost_a_file_fails(self):
        with tempfile.TemporaryDirectory() as d:
            b, record = self.record(d)
            os.unlink(os.path.join(b.path, "Info.plist"))
            self.assertTrue(any("lacks Info.plist" in p
                                for p in prov.check_bundle(b.path, record, SHA_A)))

    def test_another_wire_version_fails(self):
        with tempfile.TemporaryDirectory() as d:
            b, record = self.record(d)
            os.rename(os.path.join(b.path, "wire-version-3"),
                      os.path.join(b.path, "wire-version-4"))
            self.assertTrue(any("wire version" in p
                                for p in prov.check_bundle(b.path, record, SHA_A)))


class VerifyApkTest(unittest.TestCase):
    def apk(self, d, program):
        path = os.path.join(d, "out.apk")
        with zipfile.ZipFile(path, "w") as z:
            z.writestr("AndroidManifest.xml", b"")
            z.writestr(prov.IN_APK + "reims-graphics", program)
        return path

    def test_the_package_carries_that_program(self):
        with tempfile.TemporaryDirectory() as d:
            b = Bundle(d, program=b"program")
            record, _ = prov.make(b.path, SHA_A, os.path.join(d, "p.json"), ENV)
            self.assertEqual(prov.check_apk(self.apk(d, b"program"), record), [])

    def test_another_program_in_the_package_fails(self):
        with tempfile.TemporaryDirectory() as d:
            b = Bundle(d, program=b"program")
            record, _ = prov.make(b.path, SHA_A, os.path.join(d, "p.json"), ENV)
            problems = prov.check_apk(self.apk(d, b"another"), record)
            self.assertTrue(any("hashes to" in p for p in problems))

    def test_a_package_without_a_bundle_fails(self):
        with tempfile.TemporaryDirectory() as d:
            b = Bundle(d)
            record, _ = prov.make(b.path, SHA_A, os.path.join(d, "p.json"), ENV)
            path = os.path.join(d, "empty.apk")
            with zipfile.ZipFile(path, "w") as z:
                z.writestr("AndroidManifest.xml", b"")
            self.assertTrue(prov.check_apk(path, record))


class LineTest(unittest.TestCase):
    """What a log reader looks for: one line, PASS or FAIL."""

    def run_main(self, argv):
        out = io.StringIO()
        import contextlib
        with contextlib.redirect_stdout(out):
            code = prov.main(argv)
        return code, out.getvalue().strip()

    def test_make_then_verify_prints_pass(self):
        with tempfile.TemporaryDirectory() as d:
            b = Bundle(d)
            p = os.path.join(d, "p.json")
            code, line = self.run_main(["make", "--bundle", b.path, "--head-sha", SHA_A,
                                        "--out", p])
            self.assertEqual(code, 0)
            self.assertTrue(line.startswith("GPU BUNDLE MATCH: PASS"), line)
            code, line = self.run_main(["verify", "--bundle", b.path, "--provenance", p,
                                        "--head-sha", SHA_A])
            self.assertEqual(code, 0)
            self.assertTrue(line.startswith("GPU BUNDLE MATCH: PASS"), line)

    def test_a_foreign_commit_prints_fail_and_exits_1(self):
        with tempfile.TemporaryDirectory() as d:
            b = Bundle(d)
            p = os.path.join(d, "p.json")
            self.run_main(["make", "--bundle", b.path, "--head-sha", SHA_A, "--out", p])
            code, line = self.run_main(["verify", "--bundle", b.path, "--provenance", p,
                                        "--head-sha", SHA_B])
            self.assertEqual(code, 1)
            self.assertTrue(line.startswith("GPU BUNDLE MATCH: FAIL"), line)


if __name__ == "__main__":
    unittest.main()
