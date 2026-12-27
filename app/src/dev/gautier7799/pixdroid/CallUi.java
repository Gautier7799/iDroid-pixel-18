// SPDX-License-Identifier: GPL-3.0-or-later

package dev.gautier7799.pixdroid;

import android.app.Activity;
import android.content.Intent;
import android.graphics.Color;
import android.graphics.drawable.GradientDrawable;
import android.net.Uri;
import android.os.Handler;
import android.os.Looper;
import android.provider.Settings;
import android.text.InputType;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.Button;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.TextView;

import java.lang.ref.WeakReference;

/**
 * The phone's calls where PixeliDroid can reach them: a number typed and a dial that asks Android
 * Telecom for it, and the call that rings or is up with the two buttons it allows. iOS draws its
 * own call when the guest asks for one; this is the same call, reachable without the guest.
 */
final class CallUi {
    private static WeakReference<CallUi> current = new WeakReference<>(null);

    private static final long START_POLL_MS = 700;

    private final Activity activity;
    private final FrameLayout root;
    private final LinearLayout sheet;
    private final TextView state;
    private final EditText typed;
    private final Button answer;
    private final Button end;
    private final Button permissions;
    private final Handler main = new Handler(Looper.getMainLooper());
    private int pollsLeft;

    /**
     * Telecom accepting a request is not a call: it is asked whether it has one, twelve times over
     * eight seconds. A delay alone would report a call that never started as started, or one that
     * started and was answered instantly as failed.
     */
    private final Runnable started = new Runnable() {
        @Override public void run() {
            if (CallControl.inCall(activity) || !CallLink.STATE_IDLE.equals(CallLink.lastState())) return;
            if (--pollsLeft > 0) {
                main.postDelayed(this, START_POLL_MS);
                return;
            }
            say("لم تبدأ المكالمة: Telecom لا يرى مكالمة — لا حساب اتصال يصلح لها");
        }
    };

    private final CallLink.Listener listener = new CallLink.Listener() {
        @Override public void onCallState(String callState, String number, boolean incoming) {
            activity.runOnUiThread(() -> show(callState, number, incoming));
        }
    };

    private CallUi(Activity a) {
        activity = a;

        root = new FrameLayout(a);
        root.setLayoutParams(new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
        // Only what it draws takes a touch: the guest's screen underneath keeps its own.
        root.setClickable(false);
        root.setFocusable(false);

        sheet = new LinearLayout(a);
        sheet.setOrientation(LinearLayout.VERTICAL);
        sheet.setVisibility(View.GONE);
        sheet.setPadding(dp(16), dp(12), dp(16), dp(12));
        sheet.setBackground(round(Color.parseColor("#E6101010"), dp(16)));
        FrameLayout.LayoutParams sheetParams = new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        sheetParams.gravity = Gravity.TOP | Gravity.CENTER_HORIZONTAL;
        sheetParams.topMargin = dp(24);
        root.addView(sheet, sheetParams);

        state = new TextView(a);
        state.setTextColor(Color.WHITE);
        state.setTextSize(TypedValue.COMPLEX_UNIT_SP, 15);
        state.setGravity(Gravity.CENTER_HORIZONTAL);
        sheet.addView(state);

        typed = new EditText(a);
        typed.setHint("رقم الهاتف");
        typed.setHintTextColor(Color.parseColor("#80FFFFFF"));
        typed.setTextColor(Color.WHITE);
        typed.setTextSize(TypedValue.COMPLEX_UNIT_SP, 16);
        typed.setSingleLine(true);
        typed.setInputType(InputType.TYPE_CLASS_PHONE);
        typed.setMinWidth(dp(200));
        sheet.addView(typed);

        // The keypad on the screen below belongs to the guest's own phone app: it draws the
        // digits and keeps them, so a number typed there never reaches this field. These keys
        // are this panel's, and what they type is what `اتصال` dials.
        LinearLayout pad = new LinearLayout(a);
        pad.setOrientation(LinearLayout.VERTICAL);
        sheet.addView(pad);
        for (String[] keys : new String[][] {
                {"1", "2", "3"}, {"4", "5", "6"}, {"7", "8", "9"}, {"*", "0", "#"}, {"⌫", "+"}}) {
            LinearLayout row = new LinearLayout(a);
            row.setOrientation(LinearLayout.HORIZONTAL);
            row.setGravity(Gravity.CENTER_HORIZONTAL);
            pad.addView(row);
            for (String key : keys) {
                Button k = button(key, Color.parseColor("#3A3A3C"));
                LinearLayout.LayoutParams kp = new LinearLayout.LayoutParams(dp(64), dp(44));
                kp.setMargins(dp(2), dp(2), dp(2), dp(2));
                row.addView(k, kp);
                k.setOnClickListener(v -> key(key));
            }
        }

        LinearLayout buttons = new LinearLayout(a);
        buttons.setOrientation(LinearLayout.HORIZONTAL);
        buttons.setGravity(Gravity.CENTER_HORIZONTAL);
        sheet.addView(buttons);

        Button dial = button("اتصال", Color.parseColor("#34C759"));
        dial.setOnClickListener(v -> place());
        buttons.addView(dial);

        answer = button("رد", Color.parseColor("#34C759"));
        answer.setVisibility(View.GONE);
        answer.setOnClickListener(v -> take());
        buttons.addView(answer);

        end = button("إنهاء", Color.parseColor("#FF3B30"));
        end.setVisibility(View.GONE);
        end.setOnClickListener(v -> hang());
        buttons.addView(end);

        permissions = button("منح أذونات المكالمات", Color.parseColor("#FF9F0A"));
        permissions.setVisibility(View.GONE);
        permissions.setOnClickListener(v -> askOrOpen());
        sheet.addView(permissions);

        Button close = button("✕", Color.parseColor("#3A3A3C"));
        close.setOnClickListener(v -> sheet.setVisibility(View.GONE));
        buttons.addView(close);

        final Button open = button("📞", Color.parseColor("#E6303030"));
        FrameLayout.LayoutParams openParams = new FrameLayout.LayoutParams(dp(56), dp(56));
        openParams.gravity = Gravity.BOTTOM | Gravity.END;
        openParams.rightMargin = dp(16);
        openParams.bottomMargin = dp(120);
        open.setOnClickListener(v -> {
            boolean shown = sheet.getVisibility() == View.VISIBLE;
            sheet.setVisibility(shown ? View.GONE : View.VISIBLE);
            if (!shown) {
                typed.requestFocus();
                refreshPermissions();
            }
        });
        root.addView(open, openParams);
    }

    /** The view to add to the stage, and the points it reports the phone's calls to. */
    static View attach(Activity a) {
        CallUi ui = new CallUi(a);
        current = new WeakReference<>(ui);
        CallLink.setListener(ui.listener);
        return ui.root;
    }

    private Button button(String label, int colour) {
        Button b = new Button(activity);
        b.setText(label);
        b.setTextColor(Color.WHITE);
        b.setTextSize(TypedValue.COMPLEX_UNIT_SP, 14);
        b.setBackground(round(colour, dp(20)));
        b.setPadding(dp(14), dp(6), dp(14), dp(6));
        LinearLayout.LayoutParams p = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        p.setMargins(dp(4), dp(8), dp(4), 0);
        b.setLayoutParams(p);
        return b;
    }

    private static GradientDrawable round(int colour, int radius) {
        GradientDrawable d = new GradientDrawable();
        d.setColor(colour);
        d.setCornerRadius(radius);
        return d;
    }

    private int dp(int value) {
        return Math.round(value * activity.getResources().getDisplayMetrics().density);
    }

    /** What a call still lacks, said where the buttons are. */
    private void refreshPermissions() {
        boolean dial = CallLink.granted(activity);
        boolean answer = CallControl.allowed(activity);
        boolean hear = CallLink.listening(activity);
        if (dial && answer && hear) {
            permissions.setVisibility(View.GONE);
            return;
        }
        String missing = !dial ? "الاتصال" : !answer ? "الرد والإنهاء" : "قراءة حالة المكالمة";
        permissions.setText("منح إذن " + missing);
        permissions.setVisibility(dial && answer && hear ? View.GONE : View.VISIBLE);
    }

    /** Asks again when the system will still ask, and opens the app's settings when it will not. */
    private void askOrOpen() {
        if (CallLink.canAsk(activity)) {
            CallLink.ask(activity);
            say("وافق على الأذونات ثم اضغط اتصال");
            return;
        }
        say("الأذونات مرفوضة نهائياً: فعّلها من إعدادات التطبيق");
        try {
            Intent settings = new Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
                    Uri.fromParts("package", activity.getPackageName(), null));
            settings.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
            activity.startActivity(settings);
        } catch (RuntimeException e) {
            say("افتح إعدادات التطبيق وفعّل إذن الهاتف");
        }
    }

    /** One key of the panel's keypad: a digit of its field, or one taken back. */
    private void key(String key) {
        if ("⌫".equals(key)) {
            String t = typed.getText().toString();
            if (!t.isEmpty()) typed.setText(t.substring(0, t.length() - 1));
        } else {
            typed.append(key);
        }
        typed.setSelection(typed.getText().length());
    }

    /** Asks Telecom for the number typed, and says why if it would not be asked. */
    private void place() {
        if (CallControl.normalize(typed.getText().toString()).isEmpty()) {
            say("اكتب الرقم في الحقل: لوحة الأرقام في هذا الصندوق هي لوحة الاتصال، ولوحة الشاشة خلفه للضيف");
            typed.requestFocus();
            return;
        }
        String refusal = CallControl.dial(activity, typed.getText().toString());
        if (refusal.isEmpty()) {
            say("جارٍ الاتصال…");
            main.removeCallbacks(started);
            pollsLeft = 12;
            main.postDelayed(started, START_POLL_MS);
            return;
        }
        if (CallControl.REFUSED_PERMISSION.equals(refusal)) CallLink.ask(activity);
        say(CallControl.reason(refusal));
    }

    private void take() {
        if (!CallControl.answer(activity)) {
            CallLink.ask(activity);
            say(CallControl.reason(CallControl.REFUSED_STATE));
            return;
        }
        say("رددت على المكالمة");
    }

    private void hang() {
        if (!CallControl.hangUp(activity)) {
            CallLink.ask(activity);
            say(CallControl.reason(CallControl.REFUSED_STATE));
            return;
        }
        say("أنهيت المكالمة");
    }

    private void say(String text) {
        state.setText(text);
        sheet.setVisibility(View.VISIBLE);
    }

    /** What the phone reports, as the sheet shows it. */
    private void show(String callState, String number, boolean incoming) {
        main.removeCallbacks(started);
        if (CallLink.STATE_IDLE.equals(callState)) {
            state.setText("لا مكالمة");
            answer.setVisibility(View.GONE);
            end.setVisibility(View.GONE);
            sheet.setVisibility(View.GONE);
            return;
        }
        String who = number == null || number.isEmpty() ? "رقم غير معروف" : number;
        if ("ringing".equals(callState)) {
            state.setText("مكالمة واردة من " + who);
            answer.setVisibility(View.VISIBLE);
            end.setVisibility(View.VISIBLE);
        } else if ("answered".equals(callState)) {
            state.setText("مكالمة جارية مع " + who);
            answer.setVisibility(View.GONE);
            end.setVisibility(View.VISIBLE);
        } else {
            state.setText("جارٍ الاتصال بـ " + who);
            answer.setVisibility(View.GONE);
            end.setVisibility(View.VISIBLE);
        }
        sheet.setVisibility(View.VISIBLE);
    }
}
