# SPDX-License-Identifier: GPL-3.0-or-later

"""The SIM report has one layout, and four files have to agree on it.

The app fills it, hostlink carries it as 'IDCL', the kernel keeps it and answers
net.idroid.cellular with it, and the guest daemon reads that answer. A change to any of the
four that the others do not follow shows up as a status bar with no SIM in it, so the sizes,
the magic and the sysctl name are read from the sources here.
"""

import re
import unittest
from pathlib import Path

ROOT = Path(__file__).resolve().parents[2]
CELL_H = (ROOT / "kernel/cellular.h").read_text()
CELL_CPP = (ROOT / "kernel/cellular.cpp").read_text()
HOSTLINK = (ROOT / "kernel/hostlink.cpp").read_text()
SYSCTL = (ROOT / "kernel/bsd_sysctl.cpp").read_text()
MAIN = (ROOT / "kernel/main.cpp").read_text()
DAEMON = (ROOT / "guest/cellular/idroid-cellular.m").read_text()
CMAKE = (ROOT / "CMakeLists.txt").read_text()


class CellularContractTest(unittest.TestCase):
    def test_the_magic_is_the_same_on_both_sides_of_hostlink(self):
        self.assertIn("kMagic = 0x4c434449", CELL_H, "the header does not name 'IDCL'")
        self.assertIn("cellular::kMagic", HOSTLINK, "hostlink does not read the header's magic")
        self.assertIn("report(report)", HOSTLINK, "a report is received and dropped")

    def test_the_report_is_the_size_the_guest_reads(self):
        self.assertIn("sizeof(Report) == 128", CELL_H)
        self.assertIn("sizeof(struct Value) == 132", DAEMON,
                      "the daemon's value is not the generation and two SIMs")
        self.assertIn("static_assert(sizeof v == 132)", SYSCTL,
                      "the kernel answers with a different size")

    def test_the_sim_is_the_one_the_daemon_prints(self):
        sim = re.search(r"struct Sim \{(.*?)\};", CELL_H, re.S).group(1)
        self.assertIn("uint8_t status", sim)
        self.assertIn("uint8_t bars", sim)
        self.assertIn("uint8_t type", sim)
        self.assertIn("char carrier[61]", sim)
        guest = re.search(r"struct Sim \{(.*?)\};", DAEMON, re.S).group(1)
        for field in ("status", "bars", "type", "carrier[61]"):
            self.assertIn(field, guest, f"the daemon's Sim has no {field}")

    def test_the_sysctl_name_is_the_one_the_daemon_asks_for(self):
        self.assertIn('"net.idroid.cellular"', DAEMON)
        self.assertIn('kCellularName[] = "net.idroid.cellular"', SYSCTL)
        for site in ("reply_oid(&kCellularOid", "name[0] == kCellularOid",
                     "kCellularName, a[1]"):
            self.assertIn(site, SYSCTL, f"{site} is missing: the name and the number disagree")

    def test_the_state_is_made_with_the_other_shared_state(self):
        """Beside the battery's and the location's, in the same place: made once, before a fork."""
        self.assertIn("cellular::init()", MAIN)
        self.assertLess(MAIN.index("battery::init()"), MAIN.index("cellular::init()"))

    def test_the_sender_writes_the_layout_the_kernel_reads(self):
        link = (ROOT / "app/src/dev/gautier7799/pixdroid/CellularLink.java").read_text()
        self.assertIn("MAGIC = 0x4c434449", link)
        self.assertIn("ByteBuffer.allocate(4 + SIMS * (3 + CellularMapping.CARRIER_BYTES))", link,
                      "the record is not the magic and two SIMs of the kernel's size")
        self.assertIn("b.put((byte) status).put((byte) sim.bars)", link)
        self.assertIn("CellularMapping.carrier(sim.carrier)", link)
        self.assertIn("BatteryLink.post(app, b.array())", link,
                      "the record does not leave over the link the kernel reads")
        activity = (ROOT / "app/src/dev/gautier7799/pixdroid/MainActivity.java").read_text()
        self.assertIn("CellularLink.start(this)", activity)
        self.assertIn("CellularLink.stop()", activity)

    def test_the_kernel_builds_the_new_source(self):
        self.assertIn("kernel/cellular.cpp", CMAKE)

    def test_the_daemon_publishes_and_does_not_answer(self):
        """Upstream's choice: overrides written, no CoreTelephony service answered."""
        self.assertIn("STStatusBarOverridesStatusDomainPublisher", DAEMON)
        self.assertNotIn("commcenter", DAEMON, "the daemon answers CoreTelephony after all")


if __name__ == "__main__":
    unittest.main()
