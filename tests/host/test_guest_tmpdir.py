# SPDX-License-Identifier: GPL-3.0-or-later

"""A guest test that needs a temporary directory uses the one the tree makes.

The iOS SDK declares mkdtemp for BSD and hides it when a test asks for POSIX alone, and the same
error has now cost two builds from two files - notify.c, then smsstore.c. tmpdir.h has the
replacement; this holds every guest test to it, so the third is caught by a test and not by a Mac
runner fifteen minutes into a build.
"""

import re
import unittest
from pathlib import Path

ROOT = Path(__file__).resolve().parents[2]
GUEST = ROOT / "tests/guest"


class GuestTmpdir(unittest.TestCase):
    def test_no_guest_test_calls_mkdtemp_directly(self):
        offenders = []
        for path in sorted(GUEST.glob("*.c")):
            text = path.read_text()
            for match in re.finditer(r"^\s*(?:if\s*\(\s*)?mkdtemp\s*\(", text, re.M):
                line = text[:match.start()].count("\n") + 1
                offenders.append("%s:%d" % (path.relative_to(ROOT), line))
        self.assertEqual([], offenders,
                         "these call mkdtemp; include tests/guest/tmpdir.h and use idld_tmpdir: "
                         + ", ".join(offenders))

    def test_what_uses_the_helper_includes_it(self):
        for path in sorted(GUEST.glob("*.c")):
            text = path.read_text()
            if "idld_tmpdir(" not in text:
                continue
            self.assertIn('#include "tmpdir.h"', text,
                          "%s uses idld_tmpdir without including tmpdir.h" % path.name)

    def test_the_helper_keeps_mkdtemps_contract(self):
        text = (GUEST / "tmpdir.h").read_text()
        self.assertIn("mkdir(template, 0700)", text)   # the directory is private
        self.assertIn("'X'", text)                     # only six trailing X's are replaced
        self.assertIn("errno = EEXIST", text)          # a name it could not find is an error


if __name__ == "__main__":
    unittest.main()
