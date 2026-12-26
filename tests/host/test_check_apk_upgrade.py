# SPDX-License-Identifier: GPL-3.0-or-later

"""The upgrade check: the three reasons Android refuses an APK, and the manifest they come from.

The manifest here is a real binary one, built chunk by chunk the way aapt2 builds it, so the
parser is held to the format and not to a dictionary that happens to look like it.
"""

import importlib.util
import struct
import subprocess
import sys
import tempfile
import unittest
import zipfile
from pathlib import Path

ROOT = Path(__file__).resolve().parents[2]
SPEC = importlib.util.spec_from_file_location(
    "check_apk_upgrade", ROOT / "scripts/check-apk-upgrade.py")


def load():
    module = importlib.util.module_from_spec(SPEC)
    SPEC.loader.exec_module(module)
    return module


def string_pool(strings):
    encoded = [s.encode("utf-16-le") for s in strings]
    offsets, body = [], b""
    for text in encoded:
        offsets.append(len(body))
        body += struct.pack("<H", len(text) // 2) + text + b"\x00\x00"
    while len(body) % 4:
        body += b"\x00"
    head = 28
    start = head + 4 * len(strings)
    chunk = struct.pack("<HHIIIIII", 0x0001, head, start + len(body), len(strings), 0, 0, start, 0)
    chunk += b"".join(struct.pack("<I", o) for o in offsets) + body
    return chunk


def start_element(strings, name, attributes):
    """A start-element chunk: attributes are (name, typed value) pairs."""
    ids = {s: i for i, s in enumerate(strings)}
    body = struct.pack("<IIHHHHHH", 0xFFFFFFFF, ids[name], 20, 20, len(attributes), 0, 0, 0)
    for attribute, (kind, value) in attributes:
        body += struct.pack("<IIIHBBI", 0xFFFFFFFF, ids[attribute], 0xFFFFFFFF, 8, 0, kind, value)
    return struct.pack("<HHIII", 0x0102, 16, 16 + len(body), 1, 0xFFFFFFFF) + body


def manifest(package, version_code, min_sdk, target_sdk):
    strings = ["manifest", "uses-sdk", "package", "versionCode", "minSdkVersion", "targetSdkVersion",
               package]
    pool = string_pool(strings)
    body = pool
    body += start_element(["manifest", "uses-sdk", "package", "versionCode", "minSdkVersion",
                           "targetSdkVersion", package],
                          "manifest", [("package", (0x03, 6)), ("versionCode", (0x10, version_code))])
    body += start_element(["manifest", "uses-sdk", "package", "versionCode", "minSdkVersion",
                           "targetSdkVersion", package],
                          "uses-sdk", [("minSdkVersion", (0x10, min_sdk)),
                                       ("targetSdkVersion", (0x10, target_sdk))])
    return struct.pack("<HHI", 0x0003, 8, 8 + len(body)) + body


def apk(directory, abis=("arm64-v8a",), code=1625, min_sdk=26, name=None):
    path = Path(directory) / (name or f"Pixdroid-{code}-{'-'.join(abis)}.apk")
    with zipfile.ZipFile(path, "w") as z:
        z.writestr("AndroidManifest.xml", manifest("dev.gautier7799.pixdroid", code, min_sdk, 37))
        for abi in abis:
            z.writestr(f"lib/{abi}/libikernel.so", b"\x7fELF")
    return path


class CheckApkUpgradeTest(unittest.TestCase):
    def setUp(self):
        self.m = load()
        self.directory = tempfile.TemporaryDirectory()
        self.addCleanup(self.directory.cleanup)

    def read(self, path):
        return self.m.parse_manifest(zipfile.ZipFile(path).read("AndroidManifest.xml"))

    def test_the_manifest_is_read_as_the_packager_wrote_it(self):
        found = self.read(apk(self.directory.name))
        self.assertEqual(found["package"], "dev.gautier7799.pixdroid")
        self.assertEqual(found["versionCode"], 1625)
        self.assertEqual(found["minSdkVersion"], 26)
        self.assertEqual(found["targetSdkVersion"], 37)

    def test_a_downgrade_is_named(self):
        found = self.read(apk(self.directory.name, code=1614))
        reasons = self.m.verdict(found, ["arm64-v8a"], over=1620, expect_code=None,
                                 abi="arm64-v8a", device_sdk=37)
        self.assertEqual(len(reasons), 1)
        self.assertIn("downgrade", reasons[0])

    def test_the_code_the_commit_count_gives_is_required(self):
        found = self.read(apk(self.directory.name, code=1625))
        reasons = self.m.verdict(found, ["arm64-v8a"], over=None, expect_code=1627,
                                 abi="arm64-v8a", device_sdk=37)
        self.assertIn("commit count 1627", reasons[0])

    def test_an_apk_without_the_phone_s_library_is_named(self):
        path = apk(self.directory.name, abis=("x86_64",))
        reasons = self.m.verdict(self.read(path), self.m.native_abis(path), over=None,
                                 expect_code=None, abi="arm64-v8a", device_sdk=37)
        self.assertIn("no library for arm64-v8a", reasons[0])

    def test_a_phone_too_old_is_named(self):
        found = self.read(apk(self.directory.name, min_sdk=34))
        reasons = self.m.verdict(found, ["arm64-v8a"], over=None, expect_code=None,
                                 abi="arm64-v8a", device_sdk=33)
        self.assertIn("above Android 33", reasons[0])

    def test_what_installs_says_nothing(self):
        path = apk(self.directory.name, code=1625)
        found = self.read(path)
        self.assertEqual(self.m.verdict(found, self.m.native_abis(path), over=1620,
                                        expect_code=1625, abi="arm64-v8a", device_sdk=37), [])
        self.assertEqual(self.m.native_abis(path), ["arm64-v8a"])

    def test_the_command_fails_the_run_it_should(self):
        good = apk(self.directory.name, code=1625)
        bad = apk(self.directory.name, code=1614, name="Pixdroid-old.apk")
        script = str(ROOT / "scripts/check-apk-upgrade.py")
        passed = subprocess.run([sys.executable, script, "--apk", str(good), "--over", "1620",
                                 "--expect-code", "1625"], capture_output=True, text=True)
        self.assertEqual(passed.returncode, 0, passed.stderr)
        failed = subprocess.run([sys.executable, script, "--apk", str(bad), "--over", "1620"],
                                capture_output=True, text=True)
        self.assertEqual(failed.returncode, 1)
        self.assertIn("downgrade", failed.stderr)


if __name__ == "__main__":
    unittest.main()
