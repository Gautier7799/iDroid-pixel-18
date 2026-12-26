# SPDX-License-Identifier: GPL-3.0-or-later

"""ios.tar from Codemagic is used only when it is this commit's archive and it is whole.

scripts/fetch-codemagic-ios.py stands between a Codemagic build and the APK job, so what it
refuses matters more than what it accepts: an archive of another commit, an archive whose SHA-256
does not match the one published beside it, an archive with no guest-cellular in it. And an
archive already in place and whole survives a later, failed download.
"""

import hashlib
import importlib.util
import io
import json
import tarfile
import tempfile
import unittest
from pathlib import Path

ROOT = Path(__file__).resolve().parents[2]
SCRIPT = ROOT / "scripts/fetch-codemagic-ios.py"


def loader():
    spec = importlib.util.spec_from_file_location("fetch_codemagic_ios", SCRIPT)
    module = importlib.util.module_from_spec(spec)
    spec.loader.exec_module(module)
    return module


FETCH = loader()
COMMIT = "256e4c69" + "0" * 32
OTHER = "9c1ee4ca" + "0" * 32


def make_tar(path, parts=FETCH.PARTS):
    with tarfile.open(path, "w") as tar:
        for part in parts:
            data = b"#!/bin/sh\n"
            info = tarfile.TarInfo(part + "/" + ("idroid-cellular" if part == "guest-cellular" else "part"))
            info.size = len(data)
            tar.addfile(info, io.BytesIO(data))
    return path


def digest(path):
    return hashlib.sha256(Path(path).read_bytes()).hexdigest()


class Fetcher(unittest.TestCase):
    def setUp(self):
        self.tmp = tempfile.TemporaryDirectory()
        self.dir = Path(self.tmp.name)
        self.out = self.dir / "ios"
        self.addCleanup(self.tmp.cleanup)

    def builds(self, entries):
        path = self.dir / "builds.json"
        path.write_text(json.dumps({"builds": entries}))
        return str(path)

    def build(self, commit=COMMIT, tar="ios.tar", sha="ios.tar.sha256", status="finished", when="1",
              packed=None):
        artifacts = []
        for name in (tar, sha):
            if name:
                artifacts.append({"name": name, "url": str(self.dir / name)})
        if packed is not None:
            (self.dir / "ios.tar.commit").write_text(packed + "\n")
            artifacts.append({"name": "ios.tar.commit", "url": str(self.dir / "ios.tar.commit")})
        return {"_id": "b" + when, "commit": commit, "status": status,
                "finishedAt": when, "artifacts": artifacts}

    def run_main(self, builds_json):
        return FETCH.main(["--commit", COMMIT, "--out", str(self.out), "--builds-json", builds_json])

    def whole_archive(self, name="ios.tar", parts=FETCH.PARTS):
        path = make_tar(self.dir / name, parts)
        (self.dir / "ios.tar.sha256").write_text("%s  ios.tar\n" % digest(path))
        return path

    def test_installs_the_archive_of_this_commit(self):
        self.whole_archive()
        self.assertEqual(0, self.run_main(self.builds([self.build()])))
        self.assertTrue(FETCH.whole(self.out / "ios.tar"))

    def test_a_newer_build_of_another_commit_is_not_used(self):
        self.whole_archive()
        self.assertEqual(1, self.run_main(self.builds([self.build(commit=OTHER, when="2")])))
        self.assertFalse((self.out / "ios.tar").exists())

    def test_an_unfinished_build_is_not_used(self):
        self.whole_archive()
        self.assertEqual(1, self.run_main(self.builds([self.build(status="building")])))
        self.assertFalse((self.out / "ios.tar").exists())

    def test_an_archive_without_the_cellular_daemon_is_refused(self):
        self.whole_archive(parts=[p for p in FETCH.PARTS if p != "guest-cellular"])
        self.assertEqual(1, self.run_main(self.builds([self.build()])))
        self.assertFalse((self.out / "ios.tar").exists())

    def test_a_checksum_that_does_not_match_is_refused(self):
        self.whole_archive()
        (self.dir / "ios.tar.sha256").write_text("%s  ios.tar\n" % ("0" * 64))
        self.assertEqual(1, self.run_main(self.builds([self.build()])))
        self.assertFalse((self.out / "ios.tar").exists())

    def test_an_archive_already_here_is_not_replaced_by_a_failed_download(self):
        self.out.mkdir(parents=True)
        kept = make_tar(self.dir / "kept.tar")
        (self.out / "ios.tar").write_bytes(kept.read_bytes())
        before = (self.out / "ios.tar").read_bytes()
        # The build offers an archive with no guest-cellular in it.
        self.whole_archive(parts=[p for p in FETCH.PARTS if p != "guest-cellular"])
        self.assertEqual(0, self.run_main(self.builds([self.build()])))
        self.assertEqual(before, (self.out / "ios.tar").read_bytes())

    def test_an_archive_packed_from_another_commit_is_refused(self):
        self.whole_archive()
        self.assertEqual(1, self.run_main(self.builds([self.build(packed=OTHER)])))
        self.assertFalse((self.out / "ios.tar").exists())

    def test_the_sidecar_naming_this_commit_is_accepted(self):
        self.whole_archive()
        self.assertEqual(0, self.run_main(self.builds([self.build(packed=COMMIT)])))
        self.assertTrue(FETCH.whole(self.out / "ios.tar"))

    def test_the_two_sidecars_are_checked_before_the_archive_is_placed(self):
        self.whole_archive()
        entry = self.build(sha=None)  # no published SHA-256: the archive is still read
        self.assertEqual(0, self.run_main(self.builds([entry])))
        self.assertTrue(FETCH.whole(self.out / "ios.tar"))


class Waiting(unittest.TestCase):
    """The job and the Codemagic build start together; the job has to wait for the build."""

    def setUp(self):
        self.spec = importlib.util.spec_from_file_location("fetch_waiting", SCRIPT)
        self.fetch = importlib.util.module_from_spec(self.spec)
        self.spec.loader.exec_module(self.fetch)
        self.slept = []
        self.now = [0.0]

    def clock(self):
        return self.now[0]

    def sleep(self, seconds):
        self.slept.append(seconds)
        self.now[0] += seconds

    def test_it_keeps_looking_until_the_archive_arrives(self):
        answers = [1, 1, 0]
        got = self.fetch.wait_for(lambda: answers.pop(0), 600, 60,
                                  clock=self.clock, sleep=self.sleep)
        self.assertEqual(0, got)
        self.assertEqual([60, 60], self.slept)

    def test_the_wait_is_spent_and_then_it_says_so(self):
        got = self.fetch.wait_for(lambda: 1, 300, 60, clock=self.clock, sleep=self.sleep)
        self.assertEqual(1, got)
        self.assertEqual([60, 60, 60, 60, 60], self.slept)

    def test_a_refusal_is_not_waited_out(self):
        got = self.fetch.wait_for(lambda: 2, 600, 60, clock=self.clock, sleep=self.sleep)
        self.assertEqual(1, got)
        self.assertEqual([], self.slept)


if __name__ == "__main__":
    unittest.main()
