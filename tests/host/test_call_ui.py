# SPDX-License-Identifier: GPL-3.0-or-later

"""The call sheet is wired to Telecom, and nothing but Telecom.

A screen that draws a call and does not place it is the state this project was in: the sheet here
is held to the calls it makes - dial, answer and end through CallControl, the state it shows coming
from CallLink, and the three permissions a call needs asked for once.
"""

import unittest
from pathlib import Path

ROOT = Path(__file__).resolve().parents[2]
APP = ROOT / "app/src/dev/gautier7799/pixdroid"


class CallUi(unittest.TestCase):
    def test_the_stage_carries_the_call_sheet(self):
        activity = (APP / "MainActivity.java").read_text()
        self.assertIn("root.addView(CallUi.attach(this));", activity)

    def test_every_button_goes_through_Telecom(self):
        ui = (APP / "CallUi.java").read_text()
        self.assertIn("CallControl.dial(activity", ui)
        self.assertIn("CallControl.answer(activity)", ui)
        self.assertIn("CallControl.hangUp(activity)", ui)
        # Nothing here places a call itself: the only Intent is the way to the app's settings.
        self.assertNotIn("ACTION_CALL", ui)
        self.assertNotIn("ACTION_DIAL", ui)
        self.assertIn("Settings.ACTION_APPLICATION_DETAILS_SETTINGS", ui)
        # The wording of a refusal stays with the refusal it names.
        self.assertNotIn("static String reason(", ui)
        self.assertIn("CallControl.reason(", ui)

    def test_the_state_shown_is_the_state_the_phone_reports(self):
        ui = (APP / "CallUi.java").read_text()
        self.assertIn("CallLink.Listener", ui)
        self.assertIn("CallLink.setListener(", ui)
        for state in ('"ringing"', '"answered"'):
            self.assertIn(state, ui)
        self.assertIn("CallLink.STATE_IDLE.equals", ui)

    def test_the_three_permissions_are_asked_for(self):
        link = (APP / "CallLink.java").read_text()
        for permission in ("CALL_PHONE", "ANSWER_PHONE_CALLS", "READ_PHONE_STATE"):
            self.assertIn("Manifest.permission." + permission, link)
        # The radio is silent without it, so an incoming call would never be drawn.
        self.assertIn("static boolean listening(Context c)", link)

    def test_a_refused_permission_is_offered_again_and_then_found_in_settings(self):
        ui = (APP / "CallUi.java").read_text()
        link = (APP / "CallLink.java").read_text()
        self.assertIn("CallLink.canAsk(activity)", ui)
        self.assertIn("CallLink.ask(activity)", ui)
        self.assertIn("static boolean canAsk(Activity a)", link)

    def test_a_call_that_never_starts_is_said_out_loud(self):
        ui = (APP / "CallUi.java").read_text()
        control = (APP / "CallControl.java").read_text()
        # Asked of Telecom, not guessed from a delay.
        self.assertIn("CallControl.inCall(activity)", ui)
        self.assertIn("static boolean inCall(Context c)", control)
        self.assertIn("t.isInCall()", control)
        self.assertNotIn("postDelayed(started, 9000)", ui)

    def test_the_panel_types_its_own_number(self):
        ui = (APP / "CallUi.java").read_text()
        # The keypad drawn below the panel belongs to the guest's phone app: its digits stay
        # there, so a number typed on it never reaches the field this panel dials.
        self.assertIn("private void key(String key)", ui)
        self.assertIn("typed.append(key)", ui)
        self.assertIn('"⌫"', ui)
        self.assertIn("k.setOnClickListener(v -> key(key))", ui)
        # An empty field says where the digits are instead of calling them invalid.
        self.assertIn("CallControl.normalize(typed.getText().toString()).isEmpty()", ui)
        self.assertIn("لوحة الأرقام في هذا الصندوق", ui)

    def test_a_call_telecom_will_not_place_is_placed_by_the_dialer_android_has(self):
        control = (APP / "CallControl.java").read_text()
        self.assertIn("static String dialler(Context c, String digits)", control)
        self.assertIn("Intent.ACTION_CALL", control)
        self.assertIn("Intent.ACTION_DIAL", control)
        self.assertIn("return REFUSED_DIALER_ONLY;", control)
        self.assertIn("case REFUSED_DIALER_ONLY:", control)

    def test_a_digit_of_an_arabic_keypad_is_a_digit(self):
        control = (APP / "CallControl.java").read_text()
        self.assertIn("u0660", control)
        self.assertIn("u06F0", control)

    def test_a_new_listener_hears_where_the_phone_already_is(self):
        link = (APP / "CallLink.java").read_text()
        self.assertIn("static void setListener(Listener l)", link)
        self.assertIn("!STATE_IDLE.equals(state)", link)


if __name__ == "__main__":
    unittest.main()
