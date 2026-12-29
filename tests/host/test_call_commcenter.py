# SPDX-License-Identifier: GPL-3.0-or-later

"""The call the guest's Phone app places reaches the phone.

A request for a call arrives at the CommCenter stand-in as one more kRequest, and the stand-in
used to pass anything it did not recognise into the unhandled branch, answer kError=0 and forget
it. That is the hole this file guards: a call request is carried to the host, with the number
Telecom needs and nothing of that number in the log.
"""

import unittest
from pathlib import Path

ROOT = Path(__file__).resolve().parents[2]
STATUS = (ROOT / "guest/telephony/ct_status_xpc.m").read_text()
PROTOCOL = (ROOT / "guest/telephony/protocol.h").read_text()
GUEST = ROOT / "guest/telephony"


class CallCommCenter(unittest.TestCase):
    def test_a_call_request_is_taken_before_the_unhandled_branch(self):
        taken = STATUS.index("handle_call_request(reqName, msg, reply);")
        unhandled = STATUS.index("UNHANDLED com.apple.commcenter.xpc kRequest")
        self.assertLess(taken, unhandled, "a call request would still be dropped as unhandled")

    def test_the_request_is_carried_to_the_phone(self):
        self.assertIn("idroid_telephony_dial(uuid, number)", STATUS)
        self.assertIn("idroid_telephony_call_answer(uuid)", STATUS)
        self.assertIn("idroid_telephony_call_end(uuid)", STATUS)
        for decl in ("idroid_telephony_dial", "idroid_telephony_call_answer", "idroid_telephony_call_end"):
            self.assertIn(decl, PROTOCOL)

    def test_the_number_is_looked_for_under_the_names_a_request_uses(self):
        for key in ("kCallNumber", "kNumber", "kDestination", "kAddress", "kPhoneNumber"):
            self.assertIn('"%s"' % key, STATUS)

    def test_the_guest_is_answered_with_a_call_identifier(self):
        self.assertIn('xpc_dictionary_set_string(reply, "kCallUUID", uuid)', STATUS)
        self.assertIn('xpc_dictionary_set_string(reply, "kCallState"', STATUS)

    def test_the_phone_app_s_dial_is_taken_from_its_own_interface(self):
        # The Phone app asks the NSXPC service, not the raw commcenter one: a dial selector there
        # used to end in the unhandled branch with the number in its arguments.
        service = (GUEST / "ct_xpc_service.m").read_text()
        self.assertIn("static bool idtl_call_forward(NSString *selName, NSInvocation *invocation)", service)
        self.assertIn("idroid_telephony_dial(uuid, number.UTF8String)", service)
        self.assertIn('if (idtl_call_forward(selName, anInvocation))', service)
        # The number is read from whatever the request keeps it in, never from a guess at a key.
        self.assertIn("static NSString *idtl_call_number(id obj)", service)
        self.assertIn('@"destinationID", @"phoneNumber", @"address", @"handle", @"digits"', service)
        # A selector that merely says "accept" is not a call.
        self.assertIn('BOOL call = [lower containsString:@"call"];', service)

    def test_no_number_is_written_to_the_log(self):
        # The keys of a request may be logged; its values may not.
        self.assertIn("log_keys(msg)", STATUS)
        self.assertNotIn("xpc_copy_description(msg)", STATUS)
        self.assertNotIn("kCallNumber\", %s", STATUS)


    def test_stage0_diagnostics_never_log_sensitive_values(self):
        service = (GUEST / "ct_xpc_service.m").read_text()
        self.assertIn("idtl_log_xpc_invocation_meta", service)
        self.assertIn("NSStringFromClass([obj class])", service)
        self.assertIn("idroid-diag: sendRequest class=%@ super=%@ perform=%d replySig=%s", service)
        self.assertNotIn("ex.reason", service)
        self.assertNotIn("xpc_copy_description", STATUS)
        self.assertIn("idtl_xpc_type_name(value)", STATUS)
        self.assertIn("idroid-diag: commcenter keys=[%@]", STATUS)

    def test_stage0_ctxpc_forwarding_is_opt_in(self):
        service = (GUEST / "ct_xpc_service.m").read_text()
        self.assertIn('getenv("IDROID_CALL_CTXPC_FORWARD")', service)
        self.assertIn('strcmp(forwardEnv, "1") == 0', service)
        self.assertIn("idtl_call_forward(selName, anInvocation)", service)

    def test_floating_panel_is_untouched(self):
        ui = (ROOT / "app/src/dev/gautier7799/pixdroid/CallUi.java").read_text()
        self.assertIn("CallControl.dial(activity", ui)


if __name__ == "__main__":
    unittest.main()
