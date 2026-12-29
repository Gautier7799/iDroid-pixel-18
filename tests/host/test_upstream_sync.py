# SPDX-License-Identifier: GPL-3.0-or-later
"""Upstream iDroid is read, not merged: the script says what is worth reading first.

`scripts/upstream-sync.py` maps upstream's paths onto this fork's renamed package and sorts the
changed files by what a port would cost, so these pin the mapping, the sorting and the ledger
`docs/upstream.lock` - the part that decides which upstream pull request a later session reads.
"""

import importlib.util
import json
import unittest
from pathlib import Path

ROOT = Path(__file__).resolve().parents[2]
SCRIPT = ROOT / "scripts/upstream-sync.py"
LOCK = ROOT / "docs/upstream.lock"
WORKFLOW = ROOT / ".github/workflows/upstream-sync.yml"
DOC = ROOT / "docs/upstream.md"


def loader():
    spec = importlib.util.spec_from_file_location("upstream_sync", SCRIPT)
    module = importlib.util.module_from_spec(spec)
    spec.loader.exec_module(module)
    return module


class UpstreamSyncTest(unittest.TestCase):
    def setUp(self):
        self.sync = loader()

    def test_the_rename_is_mapped_and_the_rest_is_the_same_path(self):
        self.assertEqual(
            self.sync.local_path("app/src/dev/idroid/panel/Kernel.java"),
            "app/src/dev/gautier7799/pixdroid/Kernel.java")
        self.assertEqual(self.sync.local_path("kernel/proc.cpp"), "kernel/proc.cpp")

    def test_a_missing_file_is_its_feature_first(self):
        self.assertEqual(self.sync.verdict({"path": "x"}, None), "missing")
        self.assertEqual(self.sync.verdict({"path": "x"}, {"missing": True, "lines": None}), "missing")

    def test_drift_decides_between_porting_and_adapting(self):
        close = {"missing": False, "lines": self.sync.PORTABLE_DRIFT}
        far = {"missing": False, "lines": self.sync.PORTABLE_DRIFT + 1}
        self.assertEqual(self.sync.verdict({"path": "x"}, close), "port")
        self.assertEqual(self.sync.verdict({"path": "x"}, far), "adapt")
        # An unmeasured file is not proof of drift: it stays a candidate.
        self.assertEqual(self.sync.verdict({"path": "x"}, {"missing": False, "lines": None}), "port")

    def test_the_report_puts_the_portable_before_what_is_missing(self):
        answer = {"ahead_by": 2, "commits": [{"sha": "a" * 40, "message": "one"}],
                  "files": [
                      {"path": "app/src/dev/idroid/panel/Gone.java", "status": "added",
                       "additions": 900, "deletions": 0},
                      {"path": "app/src/dev/idroid/panel/Kernel.java", "status": "modified",
                       "additions": 4, "deletions": 1},
                  ]}
        locals_ = {"app/src/dev/idroid/panel/Gone.java": {"path": "x", "missing": True, "lines": None},
                   "app/src/dev/idroid/panel/Kernel.java":
                       {"path": "app/src/dev/gautier7799/pixdroid/Kernel.java",
                        "missing": False, "lines": 3}}
        text = self.sync.report("tiann/iDroid", "b" * 40, "main", answer, locals_)
        head, rest = text.split("## Files this tree has, close to upstream's: port these", 1)
        self.assertIn("## Files this tree does not have: their feature comes first", rest)
        self.assertIn("`app/src/dev/idroid/panel/Kernel.java`", rest.split("## Files this tree")[0])
        self.assertLess(rest.index("Kernel.java"), rest.index("Gone.java"))
        self.assertIn("absent here", rest)
        self.assertIn("2 commit(s)", head)


class LedgerTest(unittest.TestCase):
    """What a later session reads: a port names its pull request and where it went."""

    def setUp(self):
        self.lock = json.loads(LOCK.read_text(encoding="utf-8"))

    def test_a_ported_change_says_where_it_lives(self):
        self.assertTrue(self.lock["ported"])
        for entry in self.lock["ported"]:
            self.assertIsInstance(entry["pr"], int)
            self.assertTrue(entry["where"])
            self.assertTrue(any(path.strip() for path in entry["where"].split(",")))

    def test_a_written_off_change_says_why_it_was_not_taken(self):
        self.assertTrue(self.lock["written_off"])
        for entry in self.lock["written_off"]:
            self.assertIsInstance(entry["pr"], int)
            self.assertGreaterEqual(len(entry["why"]), 20)

    def test_the_base_is_a_commit(self):
        self.assertRegex(self.lock["base"], r"^[0-9a-f]{40}$")
        self.assertEqual(self.lock["reviewed"], self.lock["base"][:10])

    def test_the_weekly_report_runs_and_the_documents_name_the_commands(self):
        workflow = WORKFLOW.read_text(encoding="utf-8")
        self.assertIn('cron: "0 6 * * 1"', workflow)
        self.assertIn("workflow_dispatch", workflow)
        self.assertIn("scripts/upstream-sync.py", workflow)
        doc = DOC.read_text(encoding="utf-8")
        for command in ("--fetch", "--json", "--mark-reviewed"):
            self.assertIn(command, doc)
        self.assertIn("docs/upstream.lock", doc)


if __name__ == "__main__":
    unittest.main()
