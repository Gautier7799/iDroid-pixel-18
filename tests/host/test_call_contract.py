# SPDX-License-Identifier: GPL-3.0-or-later

"""A call from the guest's Phone app reaches Android Telecom through one agreed set of frames.

The guest asks over /dev/idroid-telephony, the app answers through Telecom, and both sides read
the same constants in two languages. A number that the guest dials and the app cannot parse, or a
result the guest does not read, is a call that never happens while the screen says it did, so the
opcodes, the JSON keys and the states are pinned here against the sources on both sides.
"""

import re
import unittest
from pathlib import Path

ROOT = Path(__file__).resolve().parents[2]
PROTOCOL = (ROOT / "guest/telephony/protocol.h").read_text()
LINK = (ROOT / "app/src/dev/gautier7799/pixdroid/TelephonyLink.java").read_text()
CALL_LINK = (ROOT / "app/src/dev/gautier7799/pixdroid/CallLink.java").read_text()
CONTROL = (ROOT / "app/src/dev/gautier7799/pixdroid/CallControl.java").read_text()
EVENTS = (ROOT / "app/src/dev/gautier7799/pixdroid/CallEvents.java").read_text()
MAIN = (ROOT / "app/src/dev/gautier7799/pixdroid/MainActivity.java").read_text()
MANIFEST = (ROOT / "app/AndroidManifest.xml").read_text()

OPCODES = ("CALL_DIAL", "CALL_ANSWER", "CALL_END", "CALL_RESULT", "CALL_STATE")
STATES = ("idle", "ringing", "offhook", "answered")


class CallContract(unittest.TestCase):
    def test_the_domain_is_the_one_the_app_registers(self):
        self.assertIn("#define IDTL_DOMAIN_CALL 0x0300u", PROTOCOL)
        self.assertIn("DOMAIN_CALL = 0x0300", LINK)

    def test_every_opcode_reads_the_same_in_both_languages(self):
        numbers = {
            "CALL_DIAL": "0x0301",
            "CALL_ANSWER": "0x0302",
            "CALL_END": "0x0303",
            "CALL_RESULT": "0x0304",
            "CALL_STATE": "0x0305",
        }
        for name, value in numbers.items():
            self.assertIn("IDTL_MSG_%s = %s" % (name, value), PROTOCOL, name)
            self.assertIn("MSG_%s = %s" % (name, value), LINK, name)

    def test_the_guest_side_has_the_same_five(self):
        for name in OPCODES:
            self.assertIn("IDTL_MSG_%s" % name, PROTOCOL)

    def test_the_result_carries_the_uuid_and_a_reason(self):
        for key in ('json.put("uuid"', 'json.put("ok"', 'json.put("reason"'):
            self.assertIn(key, CALL_LINK)
        self.assertIn("MSG_CALL_RESULT", CALL_LINK)
        for reason in ("no-number", "permission", "no-sim", "no-account", "no-telecom", "security", "dialer-only"):
            self.assertIn('"%s"' % reason, PROTOCOL)
            self.assertIn(reason, CONTROL)

    def test_the_state_frame_carries_the_state_the_events_and_the_number(self):
        self.assertIn('json.put("state"', CALL_LINK)
        self.assertIn('json.put("number"', CALL_LINK)
        self.assertIn('json.put("incoming"', CALL_LINK)
        # CallLink's state() is the one place an event becomes a state, and it names every state
        # the protocol documents.
        mapping = set(re.findall(r'return "([a-z]+)";', CALL_LINK))
        # The idle state may come back through its constant: resolve it rather than insist on a
        # literal, so the one place that names it stays the one place.
        idle = re.search(r'static final String STATE_IDLE = "([a-z]+)";', CALL_LINK)
        self.assertIsNotNone(idle, "CallLink lost STATE_IDLE")
        if re.search(r'return STATE_IDLE;', CALL_LINK):
            mapping.add(idle.group(1))
        self.assertEqual({"ringing", "offhook", "answered", "idle"}, mapping)
        for state in STATES:
            self.assertIn('"%s"' % state, PROTOCOL)
        # Every event the listener can report has a state.
        for event in ("INCOMING", "OUTGOING", "ANSWERED", "DISCONNECTED"):
            self.assertIn('String %s = ' % event, EVENTS)

    def test_a_call_is_placed_through_telecom_and_its_permission_is_asked(self):
        self.assertIn("TelecomManager", CONTROL)
        self.assertIn("t.placeCall(", CONTROL)
        self.assertIn('Uri.fromParts("tel"', CONTROL)
        self.assertIn("android.permission.CALL_PHONE", MANIFEST)
        self.assertIn("Manifest.permission.CALL_PHONE", CONTROL)
        self.assertIn("CallLink.ask(this)", MAIN)
        self.assertIn("CallLink.start(this)", MAIN)
        self.assertIn("CallLink.stop();", MAIN)
        self.assertIn("CallLink.REQUEST", MAIN)

    def test_a_dial_is_refused_before_telecom_is_told_anything(self):
        # The order matters: a refusal the guest can explain comes before the call is placed.
        body = CONTROL[CONTROL.index("static String dial("):]
        refusal = body.index("refusal(number, simReady(c), allowedToDial(c), accountReady(c))")
        place = body.index("t.placeCall(")
        self.assertLess(refusal, place)


if __name__ == "__main__":
    unittest.main()
