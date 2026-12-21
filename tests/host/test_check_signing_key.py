# SPDX-License-Identifier: GPL-3.0-or-later

"""check-signing-key.sh: the keystore is the identity it claims to be.

keytool is a fixture here (a stub that prints a fingerprint), so what is tested is the script:
the three outcomes, the comparison however the digest is written, and that it never prints a key.
"""

import os
import stat
import subprocess
import tempfile
import unittest
from pathlib import Path

ROOT = Path(__file__).resolve().parents[2]
SCRIPT = ROOT / "scripts" / "check-signing-key.sh"

FINGERPRINT = ("BD:56:F4:52:BE:53:58:BD:13:4E:6F:81:4A:32:0A:E9:"
               "C3:AC:82:9D:BF:4C:7D:EA:A3:F1:E3:F7:84:5B:E7:9D")
OTHER = ("18:50:EB:40:44:44:72:F9:BC:65:43:55:14:55:EB:0E:"
         "BD:9A:07:CA:E2:2A:42:F7:61:7D:03:E1:80:AC:A0:07")

KEYTOOL = """#!/bin/sh
# A keystore that opens with any password and holds one certificate.
case "$*" in
  *-list*) echo "\t SHA256: %s" ;;
esac
exit 0
"""


class CheckSigningKeyTest(unittest.TestCase):
    def setUp(self):
        self.tmp = tempfile.TemporaryDirectory()
        self.addCleanup(self.tmp.cleanup)
        self.dir = Path(self.tmp.name)
        bin_dir = self.dir / "bin"
        bin_dir.mkdir()
        keytool = bin_dir / "keytool"
        keytool.write_text(KEYTOOL % FINGERPRINT, encoding="utf-8")
        keytool.chmod(keytool.stat().st_mode | stat.S_IXUSR)
        self.env = dict(os.environ, PATH=f"{bin_dir}:{os.environ['PATH']}",
                        PIXDROID_STORE_PASS="a-password")
        self.keystore = self.dir / "pixdroid-signing.jks"
        self.keystore.write_bytes(b"not a real keystore")

    def run_script(self, *args):
        return subprocess.run(["sh", str(SCRIPT), *args], capture_output=True, text=True,
                              env=self.env)

    def test_a_password_file_is_read_instead_of_the_environment(self):
        password = self.dir / "password"
        password.write_text("from-the-file\n", encoding="utf-8")
        env = dict(self.env)
        env.pop("PIXDROID_STORE_PASS", None)
        env["PIXDROID_STORE_PASS_FILE"] = str(password)
        res = subprocess.run(["sh", str(SCRIPT), str(self.keystore), "pixdroid", FINGERPRINT],
                             capture_output=True, text=True, env=env)
        self.assertEqual(res.returncode, 0, res.stderr)
        self.assertIn(FINGERPRINT, res.stdout)
        self.assertNotIn("from-the-file", res.stdout + res.stderr)

    def test_a_password_file_that_is_not_there_is_refused(self):
        env = dict(self.env)
        env.pop("PIXDROID_STORE_PASS", None)
        env["PIXDROID_STORE_PASS_FILE"] = str(self.dir / "missing")
        res = subprocess.run(["sh", str(SCRIPT), str(self.keystore)], capture_output=True,
                             text=True, env=env)
        self.assertEqual(res.returncode, 2)
        self.assertIn("no password file", res.stderr)

    def test_a_key_that_matches_the_declaration_passes(self):
        res = self.run_script(str(self.keystore), "pixdroid", FINGERPRINT)
        self.assertEqual(res.returncode, 0, res.stderr)
        self.assertIn(FINGERPRINT, res.stdout)
        self.assertIn("the declared identity", res.stdout)

    def test_another_key_is_refused_with_both_fingerprints(self):
        res = self.run_script(str(self.keystore), "pixdroid", OTHER)
        self.assertEqual(res.returncode, 1, res.stderr)
        self.assertIn("not the declared identity", res.stderr)
        self.assertIn(FINGERPRINT, res.stderr)
        self.assertIn(OTHER, res.stderr)

    def test_a_digest_written_another_way_is_the_same_digest(self):
        res = self.run_script(str(self.keystore), "pixdroid", FINGERPRINT.replace(":", "").lower())
        self.assertEqual(res.returncode, 0, res.stderr)

    def test_no_expected_value_prints_the_one_to_declare(self):
        res = self.run_script(str(self.keystore), "pixdroid")
        self.assertEqual(res.returncode, 0, res.stderr)
        self.assertIn(FINGERPRINT, res.stdout)

    def test_a_missing_keystore_is_an_error(self):
        res = self.run_script(str(self.dir / "nothing.jks"), "pixdroid", FINGERPRINT)
        self.assertEqual(res.returncode, 2)
        self.assertIn("no ", res.stderr)

    def test_the_script_never_prints_the_password(self):
        res = self.run_script(str(self.keystore), "pixdroid", FINGERPRINT)
        self.assertNotIn("a-password", res.stdout + res.stderr)


if __name__ == "__main__":
    unittest.main()
