# SPDX-License-Identifier: GPL-3.0-or-later

"""The Mac's parts reach the APK only from the commit being built.

Two Macs can make them - xcode-27, GitHub's macOS image, and Codemagic - and the archive must
never be one of an earlier commit: the APK would carry a daemon that does not match its own host
code, and nothing in the app would say so. This file pins the three ways an archive may arrive, and
the refusals, in the files that do the work.
"""

import subprocess
import tempfile
import unittest
from pathlib import Path

ROOT = Path(__file__).resolve().parents[2]
APK = (ROOT / ".github/workflows/apk.yml").read_text()
CODEMAGIC = (ROOT / "codemagic.yaml").read_text()
PARTS = (ROOT / ".github/actions/ios-parts/action.yml").read_text()


def parts_digest(repo, commit):
    out = subprocess.run([str(ROOT / "scripts/ios-parts-sources.sh"), commit],
                         cwd=repo, capture_output=True, text=True, check=True)
    return out.stdout.strip()


class Pipeline(unittest.TestCase):
    def test_no_archive_of_an_earlier_commit_is_accepted(self):
        # The two paths that took one are gone: a named run, and the newest parts that exist.
        self.assertNotIn("guest_parts_run", APK)
        self.assertNotIn("newest run that made them", APK)

    def test_the_release_is_named_after_the_commit(self):
        # The commit whose parts this tree's sources are: on a pull request GitHub checks out a
        # synthetic merge commit, and no Mac or Codemagic build is named after that one.
        self.assertIn('gh release download "ios-parts-${PARTS_SHA}"', APK)
        self.assertIn("ios.tar.commit", APK)
        self.assertIn('!= "$PARTS_SHA"', APK)

    def test_an_archive_is_checked_before_it_is_used(self):
        self.assertIn("sha256sum -c ios.tar.sha256", APK)
        for part in ("camera", "guest-airplay", "guest-audio", "guest-gamepad", "guest-installer",
                     "guest-dns", "guest-location", "guest-telephony", "guest-cellular"):
            self.assertIn(part, APK)
            self.assertIn(part, PARTS)

    def test_the_sources_of_the_parts_are_named_not_guessed(self):
        """A workflow-only change is the same parts; a change to a compiled file is not."""
        with tempfile.TemporaryDirectory() as tmp:
            repo = Path(tmp)
            def put(path, text):
                f = repo / path
                f.parent.mkdir(parents=True, exist_ok=True)
                f.write_text(text)
            def git(*args):
                subprocess.run(["git", "-C", str(repo), *args], check=True,
                               capture_output=True, text=True)
            git("init", "-q")
            git("config", "user.email", "t@example.com")
            git("config", "user.name", "t")
            put("guest/telephony/ct_call.m", "one\n")
            put("guest/sms/test.m", "unused\n")
            put("scripts/build-telephony.sh", "echo\n")
            put(".github/workflows/apk.yml", "a\n")
            git("add", "-A"); git("commit", "-qm", "base")
            put(".github/workflows/apk.yml", "b\n")
            git("add", "-A"); git("commit", "-qm", "workflow only")
            self.assertEqual(parts_digest(repo, "HEAD"), parts_digest(repo, "HEAD~1"))
            put("guest/sms/test.m", "still unused\n")
            git("add", "-A"); git("commit", "-qm", "sms only")
            self.assertEqual(parts_digest(repo, "HEAD"), parts_digest(repo, "HEAD~2"))
            put("guest/telephony/ct_call.m", "two\n")
            git("add", "-A"); git("commit", "-qm", "a compiled file")
            self.assertNotEqual(parts_digest(repo, "HEAD"), parts_digest(repo, "HEAD~1"))

    def test_a_reused_archive_has_to_have_this_commit_s_sources(self):
        self.assertIn("scripts/ios-parts-sources.sh \"$GITHUB_SHA\"", APK)
        self.assertIn("scripts/ios-parts-sources.sh FETCH_HEAD", APK)
        self.assertIn('[ "$ours" = "$theirs" ] || continue', APK)
        # What it found is handed to `build` as this run's artifact.
        self.assertIn("name: ios", APK)

    def test_the_version_code_goes_over_what_a_phone_already_has(self):
        self.assertIn("CODE=$(( N > 1665 ? N : 1665 ))", APK)
        self.assertIn('echo "VERSION_CODE=$CODE" >> "$GITHUB_ENV"', APK)
        # And the check that the APK can install over the installed one is still there.
        self.assertIn("scripts/check-apk-upgrade.py", APK)
        self.assertIn("--over", APK)

    def test_the_parts_are_waited_for_where_the_wait_costs_nothing(self):
        # ios-kept looks once: the Mac jobs start the moment it ends, and a wait there would
        # hold them behind it.
        kept = APK[APK.index("  ios-kept:"):APK.index("  ios:")]
        self.assertNotIn("sleep 120", kept)
        self.assertNotIn("--wait", kept)
        # `build` waits, and only for this commit's parts.
        build = APK[APK.index("  build:"):]
        self.assertIn("for try in $(seq 1 23); do", build)
        self.assertIn("sleep 120", build)
        self.assertIn('= "$PARTS_SHA"', build)
        self.assertIn("PARTS_SHA: ${{ needs.ios-kept.outputs.parts_sha }}", build)
        self.assertIn("no APK is built from parts of another commit", build)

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
