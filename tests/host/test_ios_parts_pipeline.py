# SPDX-License-Identifier: GPL-3.0-or-later

"""The Mac's parts reach the APK only from the commit being built.

Two Macs can make them - xcode-27, GitHub's macOS image, and Codemagic - and the archive must
never be one of an earlier commit: the APK would carry a daemon that does not match its own host
code, and nothing in the app would say so. This file pins the three ways an archive may arrive, and
the refusals, in the files that do the work.
"""

import unittest
from pathlib import Path

ROOT = Path(__file__).resolve().parents[2]
APK = (ROOT / ".github/workflows/apk.yml").read_text()
CODEMAGIC = (ROOT / "codemagic.yaml").read_text()
PARTS = (ROOT / ".github/actions/ios-parts/action.yml").read_text()


class Pipeline(unittest.TestCase):
    def test_no_archive_of_an_earlier_commit_is_accepted(self):
        # The two paths that took one are gone: a named run, and the newest parts that exist.
        self.assertNotIn("guest_parts_run", APK)
        self.assertNotIn("newest run that made them", APK)

    def test_the_release_is_named_after_the_commit(self):
        self.assertIn('gh release download "ios-parts-${GITHUB_SHA}"', APK)
        self.assertIn("ios.tar.commit", APK)
        self.assertIn('!= "$GITHUB_SHA"', APK)

    def test_an_archive_is_checked_before_it_is_used(self):
        self.assertIn("sha256sum -c ios.tar.sha256", APK)
        for part in ("camera", "guest-airplay", "guest-audio", "guest-gamepad", "guest-installer",
                     "guest-dns", "guest-location", "guest-telephony", "guest-cellular"):
            self.assertIn(part, APK)
            self.assertIn(part, PARTS)

    def test_the_job_waits_for_the_mac_instead_of_looking_once(self):
        self.assertIn("--wait 3300 --interval 120", APK)
        # The release appears when the Codemagic build ends, so that look waits too.
        self.assertIn("for try in $(seq 1 26); do", APK)
        self.assertIn("sleep 120", APK)
        self.assertIn("timeout-minutes: 75", APK)

    def test_codemagic_packs_the_commit_beside_the_archive(self):
        self.assertIn("git rev-parse HEAD > build/ios/ios.tar.commit", CODEMAGIC)
        self.assertIn("sha256sum ios.tar > ios.tar.sha256", CODEMAGIC)
        self.assertIn("ios.tar.env", CODEMAGIC)

    def test_codemagic_publishes_where_the_apk_job_reads(self):
        self.assertIn("releases/tags/ios-parts-$SHA", CODEMAGIC)
        self.assertIn("tag_name", CODEMAGIC)
        self.assertIn("/releases/$id/assets?name=$f", CODEMAGIC)

    def test_no_token_is_written_into_the_repository(self):
        for text in (APK, CODEMAGIC):
            self.assertNotIn("ghp_", text)
            self.assertNotIn("github_pat_", text)
        # The token is read from the environment, never printed.
        self.assertIn('TOKEN="${GH_TOKEN:-${GITHUB_TOKEN:-}}"', CODEMAGIC)
        self.assertNotIn('echo "$TOKEN"', CODEMAGIC)


if __name__ == "__main__":
    unittest.main()
