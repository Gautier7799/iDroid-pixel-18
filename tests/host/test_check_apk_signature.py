# SPDX-License-Identifier: GPL-3.0-or-later

"""The certificate check, and the rules that keep a build from inventing a key."""

import importlib.util
import unittest
from pathlib import Path

ROOT = Path(__file__).resolve().parents[2]
SPEC = importlib.util.spec_from_file_location(
    "check_apk_signature", ROOT / "scripts/check-apk-signature.py")

CERT = ("3A:08:4A:80:75:E2:59:65:1E:16:CF:33:93:BD:32:43:"
        "A4:04:AF:F5:45:6D:79:EF:64:F5:B1:D7:F6:D5:5E:EB")
OTHER = ("8B:A9:71:32:08:97:E2:C7:FE:9C:A5:DC:7D:82:0E:67:"
         "31:C5:A2:C4:02:7E:1D:BE:A0:11:1E:5D:D7:72:26:77")


def load():
    module = importlib.util.module_from_spec(SPEC)
    SPEC.loader.exec_module(module)
    return module


class CheckApkSignatureTest(unittest.TestCase):
    def setUp(self):
        self.m = load()

    def test_a_fingerprint_is_read_however_it_is_written(self):
        self.assertEqual(self.m.normalize(CERT.replace(":", "").lower()), CERT)
        self.assertEqual(self.m.normalize(CERT), CERT)

    def test_what_is_not_a_sha256_is_refused(self):
        self.assertIsNone(self.m.normalize(""))
        self.assertIsNone(self.m.normalize(None))
        self.assertIsNone(self.m.normalize("3A:08:4A"))

    def test_the_same_certificate_matches_and_another_does_not(self):
        self.assertTrue(self.m.matches(CERT, CERT.replace(":", "")))
        self.assertFalse(self.m.matches(OTHER, CERT))
        self.assertFalse(self.m.matches("", CERT))

    def test_the_digest_is_read_from_apksigner_output(self):
        output = (
            "Signer #1 certificate DN: CN=Pixdroid, O=Pixdroid\n"
            "Signer #1 certificate SHA-256 digest: "
            + CERT.replace(":", "").lower() + "\n"
            "Signer #1 certificate SHA-1 digest: 2f3c1a0b\n"
            "Signer #1 certificate MD5 digest: abcd\n")
        self.assertEqual(self.m.normalize(self.m.parse_apksigner(output)), CERT)

    def test_a_digest_written_with_colons_is_the_same_digest(self):
        output = "Signer #1 certificate SHA-256 digest: " + CERT + "\n"
        self.assertEqual(self.m.normalize(self.m.parse_apksigner(output)), CERT)

    def test_apksigner_output_without_a_digest_is_an_error(self):
        with self.assertRaises(RuntimeError):
            self.m.parse_apksigner("DOES NOT VERIFY")

    def test_a_missing_expected_value_is_an_error_not_a_pass(self):
        self.assertEqual(self.m.main(["--apk", "x.apk", "--expect", ""]), 2)

    def test_ci_refuses_to_build_without_the_key(self):
        workflow = (ROOT / ".github/workflows/apk.yml").read_text(encoding="utf-8")
        self.assertIn("no ANDROID_KEYSTORE secret", workflow)
        self.assertNotIn("signed with a key made for this run", workflow)
        self.assertIn("check-apk-signature.py", workflow)
        self.assertIn("SIGNING_CERT_SHA256", workflow)

    def test_the_build_script_refuses_to_make_a_key(self):
        build = (ROOT / "scripts/build-apk.sh").read_text(encoding="utf-8")
        self.assertIn("PIXDROID_REQUIRE_KEY", build)

    def test_every_workflow_that_ships_refuses_and_verifies(self):
        for name in ("apk.yml", "apk-linux.yml"):
            workflow = (ROOT / ".github/workflows" / name).read_text(encoding="utf-8")
            self.assertIn("no ANDROID_KEYSTORE secret", workflow, name)
            self.assertNotIn("signed with a key made for this run", workflow, name)
            self.assertIn("check-apk-signature.py", workflow, name)
            self.assertIn("vars.SIGNING_CERT_SHA256", workflow, name)
            self.assertIn("PIXDROID_REQUIRE_KEY", workflow, name)

    def test_the_key_can_never_be_committed(self):
        ignore = (ROOT / ".gitignore").read_text(encoding="utf-8")
        for pattern in ("*.jks", "*.keystore", "pixdroid-signing.jks"):
            self.assertIn(pattern, ignore)

    def test_the_key_script_says_where_the_two_passwords_go(self):
        script = (ROOT / "scripts/make-signing-key.sh").read_text(encoding="utf-8")
        self.assertIn("ANDROID_KEYSTORE_PASSWORD", script)
        self.assertIn("ANDROID_KEY_PASSWORD", script)
        self.assertIn("SIGNING_CERT_SHA256", script)
        self.assertIn("git check-ignore", script)


if __name__ == "__main__":
    unittest.main()
