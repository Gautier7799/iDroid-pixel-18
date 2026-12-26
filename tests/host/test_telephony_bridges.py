# SPDX-License-Identifier: GPL-3.0-or-later

"""One bridge per mach service: what the guest listens on is what launchd registers.

A daemon that answers a mach service launchd does not list for it never receives a message, and
two daemons claiming one service is the conflict that made the telephony work answer nothing at
all. Both are read from the sources here, not from a list kept by hand.
"""

import re
import unittest
from pathlib import Path

ROOT = Path(__file__).resolve().parents[2]
GUEST = ROOT / "guest/telephony"
LAUNCHD = ROOT / "tools/fwprep/launchd.go"


def job_block(source, name):
    at = source.index(f"func {name}() map[string]any")
    depth, start = 0, source.index("{", at)
    for i in range(start, len(source)):
        if source[i] == "{":
            depth += 1
        elif source[i] == "}":
            depth -= 1
            if depth == 0:
                return source[start:i + 1]
    raise AssertionError(f"{name} has no closing brace")


def mach_services(source, name):
    block = job_block(source, name)
    at = block.index("MachServices")
    return set(re.findall(r'"(com\.apple\.[^"]+)"\s*:\s*true', block[at:]))


def listeners(path):
    """Every mach service a guest source names, which is what launchd has to register for it."""
    return set(re.findall(r'"(com\.apple\.[a-z0-9.]+\.xpc)"', path.read_text()))


class TelephonyBridgesTest(unittest.TestCase):
    def setUp(self):
        self.launchd = LAUNCHD.read_text()

    def test_every_listener_is_registered_for_its_daemon(self):
        registered = mach_services(self.launchd, "telephonyJob")
        claimed = set()
        for source in sorted(GUEST.glob("*.m")):
            claimed |= listeners(source)
        self.assertTrue(claimed, "no mach service listener found in guest/telephony")
        missing = claimed - registered
        self.assertEqual(missing, set(),
                         f"guest/telephony listens on {sorted(missing)} but idroid-telephonyd's "
                         f"job registers {sorted(registered)}")

    def test_no_two_daemons_claim_one_service(self):
        claimed = {}
        for name in ("telephonyJob", "dnsJob", "locationJob", "installerJob"):
            try:
                services = mach_services(self.launchd, name)
            except ValueError:
                continue
            for service in services:
                self.assertNotIn(service, claimed,
                                 f"{service} is claimed by {claimed.get(service)} and {name}")
                claimed[service] = name

    def test_the_old_answering_path_is_inventoried_until_it_is_removed(self):
        """Neither file goes before the transition says what has to hold first."""
        document = (ROOT / "docs/telephony-transition.md").read_text()
        for name in ("ct_xpc_service.m", "ct_status_xpc.m"):
            self.assertTrue((GUEST / name).exists(), f"{name} is gone")
            self.assertIn(name, document, f"{name} is not in the transition")

    def test_the_bridge_domains_are_distinct(self):
        protocol = (GUEST / "protocol.h").read_text()
        values = {}
        for name, value in re.findall(r"#define (IDTL_DOMAIN_\w+)\s+(0x[0-9A-Fa-f]+)u", protocol):
            if name == "IDTL_DOMAIN_MASK":
                continue
            self.assertFalse(value in values,
                             f"{name} and {values.get(value)} share {value}")
            values[value] = name

    def test_every_domain_has_a_frame_the_app_writes(self):
        """A domain the app never writes is a bridge with one side."""
        app = (ROOT / "app/src/dev/gautier7799/pixdroid/TelephonyLink.java").read_text()
        protocol = (GUEST / "protocol.h").read_text()
        messages = re.findall(r"(IDTL_MSG_\w+)\s*=\s*(0x[0-9A-Fa-f]+)", protocol)
        for name, value in re.findall(r"#define (IDTL_DOMAIN_\w+)\s+(0x[0-9A-Fa-f]+)u", protocol):
            if name in ("IDTL_DOMAIN_MASK", "IDTL_DOMAIN_SESSION"):
                continue
            short = name.replace("IDTL_DOMAIN_", "")
            self.assertIn(f"DOMAIN_{short} = {value}", app,
                          f"{name} ({value}) is not the domain the app registers")
            in_domain = [(n, v) for n, v in messages
                         if int(v, 16) & 0xFF00 == int(value, 16)]
            self.assertTrue(in_domain, f"{name} ({value}) has no frame at all")
            written = [n for n, v in in_domain
                       if "MSG_" + n.replace("IDTL_MSG_", "") in app]
            self.assertTrue(written, f"{name} ({value}) has no frame the app writes")


if __name__ == "__main__":
    unittest.main()
