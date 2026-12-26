# SPDX-License-Identifier: GPL-3.0-or-later

"""The SMS wire, as three files have to agree on it.

A message crosses Android -> kernel/guest bridge -> iOS. The app writes it (SmsRecord.java), the
guest reads it (guest/sms/sms_record.h), and both name its parts (guest/telephony/protocol.h).
Nothing here runs a phone: it fails when one side renames a field, changes an opcode or shrinks a
limit, which is the kind of change that loses a message silently.
"""

import pathlib
import re
import unittest

ROOT = pathlib.Path(__file__).resolve().parents[2]
JAVA = ROOT / "app/src/dev/gautier7799/pixdroid/SmsRecord.java"
RECORD_H = ROOT / "guest/sms/sms_record.h"
PROTOCOL_H = ROOT / "guest/telephony/protocol.h"


class SmsContractTest(unittest.TestCase):
    def setUp(self):
        self.java = JAVA.read_text()
        self.record = RECORD_H.read_text()
        self.protocol = PROTOCOL_H.read_text()

    def test_the_record_carries_the_same_fields_on_both_sides(self):
        struct = self.record.split("typedef struct {", 1)[1].split("}", 1)[0]
        fields = re.findall(r"^\s+(?:char|long long)\s+(\w+)", struct, re.M)
        self.assertIn("direction", fields)
        for field in fields:
            self.assertRegex(self.java, r"\b(?:String|long|int)\s+%s\b" % field,
                             "the guest reads %r and the app does not write it" % field)

    def test_the_body_holds_a_concatenated_message(self):
        body = int(re.search(r"#define IDLD_SMS_BODY\s+(\d+)", self.record).group(1))
        self.assertGreaterEqual(body, 10 * 160, "ten parts of 160 characters must fit")

    def test_the_opcodes_are_the_ones_the_guest_answers(self):
        guest = dict(re.findall(r"(IDTL_MSG_SMS_\w+)\s*=\s*(0x[0-9a-fA-F]+)", self.protocol))
        self.assertGreaterEqual(len(guest), 6, "the guest defines fewer SMS opcodes than the app sends")
        for name, value in guest.items():
            self.assertIn(value.lower(), self.java.lower(),
                          "%s is %s in the guest and not in the app" % (name, value))

    def test_the_spool_directories_are_the_ones_the_guest_reads(self):
        for directory in ("sms-in", "sms-out", "sms-sent"):
            self.assertIn('"%s"' % directory, self.java)
            self.assertIn(directory, self.record, "the guest does not know %s" % directory)

    def test_the_format_has_one_name(self):
        self.assertIn('NAME = "sms-v1"', self.java)
        self.assertIn("sms-v1", self.record)


if __name__ == "__main__":
    unittest.main()
