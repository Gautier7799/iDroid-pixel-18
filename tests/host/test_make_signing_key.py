# SPDX-License-Identifier: GPL-3.0-or-later

"""make-signing-key.sh: where the identity is made, and what it never says.

keytool is a fixture here (a stub that records its arguments and prints a fingerprint), so what
is tested is the script: the permanent directory, the password file that keeps the password off
the command line and out of the output, the refusal to overwrite, and the refusal to write a
keystore where git would track it.
"""

import os
import stat
import subprocess
import tempfile
import unittest
from pathlib import Path

ROOT = Path(__file__).resolve().parents[2]
SCRIPT = ROOT / "scripts" / "make-signing-key.sh"
FINGERPRINT = ("61:5F:9A:5A:FC:B0:98:7B:94:BF:3C:8C:65:A4:76:BF:"
               "2B:84:96:1B:A4:58:1B:5E:65:BE:B5:B5:6A:46:4B:60")

KEYTOOL = """#!/bin/sh
printf '%s\\n' "$@" >> "$STUB_LOG"
printf '%s\\n' "$*" >> "$STUB_LOG_LINES"
# A real keytool writes the keystore it is asked for; this one does the same, empty.
prev=
for a in "$@"; do
  [ "$prev" = "-keystore" ] && printf 'a keystore' > "$a"
  prev="$a"
done
case "$*" in
  *-list*) printf '\\t SHA256: __FINGERPRINT__\\n' ;;
esac
exit 0
""".replace("__FINGERPRINT__", FINGERPRINT)


class MakeSigningKeyTest(unittest.TestCase):
    def setUp(self):
        self.tmp = tempfile.TemporaryDirectory()
        self.addCleanup(self.tmp.cleanup)
        self.home = Path(self.tmp.name)
        bin_dir = self.home / "bin"
        bin_dir.mkdir()
        self.log = self.home / "keytool.log"
        self.lines = self.home / "keytool.lines"
        keytool = bin_dir / "keytool"
        keytool.write_text(KEYTOOL, encoding="utf-8")
        keytool.chmod(keytool.stat().st_mode | stat.S_IXUSR)
        self.env = dict(os.environ, HOME=str(self.home), STUB_LOG=str(self.log),
                        STUB_LOG_LINES=str(self.lines),
                        PATH=f"{bin_dir}:{os.environ['PATH']}")
        for name in ("PIXDROID_KEY_DIR", "PIXDROID_STORE_PASS_FILE", "ALIAS"):
            self.env.pop(name, None)
        self.key = self.home / ".pixdroid-key" / "pixdroid-signing.jks"

    def run_script(self, *args, cwd=None, **env):
        return subprocess.run(["sh", str(SCRIPT), *args], capture_output=True, text=True,
                              env=dict(self.env, **env), cwd=cwd)

    def calls_seen(self):
        if not self.lines.exists():
            return []
        return self.lines.read_text(encoding="utf-8").splitlines()

    def args_seen(self):
        return self.log.read_text(encoding="utf-8").splitlines() if self.log.exists() else []

    def test_the_key_lands_in_its_own_directory_readable_only_by_its_owner(self):
        res = self.run_script()
        self.assertEqual(res.returncode, 0, res.stderr)
        key_dir = self.home / ".pixdroid-key"
        self.assertEqual(stat.S_IMODE(key_dir.stat().st_mode), 0o700)
        self.assertIn(str(self.key), self.args_seen())

    def test_a_password_file_keeps_the_password_off_the_command_line(self):
        password = self.home / "password"
        password.write_text("a-strong-password\n", encoding="utf-8")
        password.chmod(0o600)
        res = self.run_script(PIXDROID_STORE_PASS_FILE=str(password))
        self.assertEqual(res.returncode, 0, res.stderr)
        seen = self.args_seen()
        self.assertIn("-storepass:file", seen)
        self.assertIn("-keypass:file", seen)
        self.assertNotIn("a-strong-password", " ".join(seen))
        self.assertNotIn("a-strong-password", res.stdout + res.stderr)

    def test_the_certificate_is_read_with_the_same_password_file(self):
        password = self.home / "password"
        password.write_text("a-strong-password\n", encoding="utf-8")
        res = self.run_script(PIXDROID_STORE_PASS_FILE=str(password))
        self.assertEqual(res.returncode, 0, res.stderr)
        reads = [c for c in self.calls_seen() if "-list" in c]
        self.assertEqual(len(reads), 1, reads)
        self.assertIn("-storepass:file", reads[0])

    def test_the_alias_is_pixdroid_unless_one_is_named(self):
        self.run_script()
        self.assertIn("pixdroid", self.args_seen())
        self.key.unlink()
        self.log.unlink()
        self.run_script(ALIAS="another")
        self.assertIn("another", self.args_seen())

    def test_an_existing_key_is_never_replaced(self):
        self.key.parent.mkdir(parents=True)
        self.key.write_bytes(b"the identity that exists")
        res = self.run_script()
        self.assertEqual(res.returncode, 1)
        self.assertIn("nothing was overwritten", res.stderr)
        self.assertEqual(self.key.read_bytes(), b"the identity that exists")
        self.assertEqual(self.args_seen(), [])

    def test_a_keystore_git_would_track_is_refused(self):
        repo = self.home / "repo"
        repo.mkdir()
        subprocess.run(["git", "init", "-q", str(repo)], check=True)
        target = repo / "pixdroid-signing.jks"
        res = self.run_script(str(target), cwd=str(repo))
        self.assertEqual(res.returncode, 1)
        self.assertIn("would be tracked by git", res.stderr)
        self.assertFalse(target.exists())
        self.assertEqual(self.args_seen(), [])

    def test_the_fingerprint_is_printed_and_the_password_is_not(self):
        password = self.home / "password"
        password.write_text("never-printed\n", encoding="utf-8")
        res = self.run_script(PIXDROID_STORE_PASS_FILE=str(password))
        self.assertIn(FINGERPRINT, res.stdout)
        self.assertNotIn("never-printed", res.stdout + res.stderr)


if __name__ == "__main__":
    unittest.main()
