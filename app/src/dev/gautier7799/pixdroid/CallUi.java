// SPDX-License-Identifier: GPL-3.0-or-later

package dev.gautier7799.pixdroid;

import android.app.Activity;
import android.graphics.Color;
import android.graphics.drawable.GradientDrawable;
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

    private final Activity activity;
    private final FrameLayout root;
    private final LinearLayout sheet;
    private final TextView state;
    private final EditText typed;
    private final Button answer;
    private final Button end;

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

        Button close = button("✕", Color.parseColor("#3A3A3C"));
        close.setOnClickListener(v -> sheet.setVisibility(View.GONE));
        buttons.addView(close);

        final Button open = button("📞", Color.parseColor("#E6303030"));
        FrameLayout.LayoutParams openParams = new FrameLayout.LayoutParams(dp(56), dp(56));
        openParams.gravity = Gravity.BOTTOM | Gravity.END;
        openParams.rightMargin = dp(16);
        openParams.bottomMargin = dp(120);
        open.setOnClickListener(v -> {
            sheet.setVisibility(sheet.getVisibility() == View.VISIBLE ? View.GONE : View.VISIBLE);
            if (sheet.getVisibility() == View.VISIBLE) typed.requestFocus();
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

    /** Asks Telecom for the number typed, and says why if it would not be asked. */
    private void place() {
        String refusal = CallControl.dial(activity, typed.getText().toString());
        if (refusal.isEmpty()) {
            say("جارٍ الاتصال…");
            return;
        }
        if (CallControl.REFUSED_PERMISSION.equals(refusal)) CallLink.ask(activity);
        say(reason(refusal));
    }

    private void take() {
        if (!CallControl.answer(activity)) {
            CallLink.ask(activity);
            say(reason(CallControl.REFUSED_STATE));
            return;
        }
        say("رددت على المكالمة");
    }

    private void hang() {
        if (!CallControl.hangUp(activity)) {
            CallLink.ask(activity);
            say(reason(CallControl.REFUSED_STATE));
            return;
        }
        say("أنهيت المكالمة");
    }

    /** The refusal as the person reading it needs it, not as the protocol names it. */
    static String reason(String refusal) {
        switch (refusal) {
            case CallControl.REFUSED_NUMBER: return "أدخل رقماً صالحاً";
            case CallControl.REFUSED_PERMISSION: return "التطبيق لا يملك إذن الاتصال";
            case CallControl.REFUSED_SIM: return "لا توجد شريحة جاهزة";
            case CallControl.REFUSED_TELECOM: return "خدمة الاتصال في النظام غير متاحة";
            case CallControl.REFUSED_SECURITY: return "النظام رفض المكالمة";
            default: return "لا توجد مكالمة للرد عليها أو إنهائها";
        }
    }

    private void say(String text) {
        state.setText(text);
        sheet.setVisibility(View.VISIBLE);
    }

    /** What the phone reports, as the sheet shows it. */
    private void show(String callState, String number, boolean incoming) {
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
