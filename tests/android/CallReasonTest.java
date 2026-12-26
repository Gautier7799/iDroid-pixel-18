// SPDX-License-Identifier: GPL-3.0-or-later

package dev.gautier7799.pixdroid;

import java.lang.reflect.Method;

/**
 * What a refusal reads as: the sentence the call sheet shows when Telecom will not place, answer
 * or end the call. The wording lives with the refusals it names, so it is held to them here.
 */
public final class CallReasonTest {
    public static void main(String[] args) {
        Method reason = method();
        expect(reason, CallControl.REFUSED_NUMBER, "أدخل رقماً صالحاً");
        expect(reason, CallControl.REFUSED_PERMISSION, "التطبيق لا يملك إذن الاتصال");
        expect(reason, CallControl.REFUSED_SIM, "لا توجد شريحة جاهزة");
        expect(reason, CallControl.REFUSED_TELECOM, "خدمة الاتصال في النظام غير متاحة");
        expect(reason, CallControl.REFUSED_SECURITY, "النظام رفض المكالمة");
        expect(reason, CallControl.REFUSED_STATE, "لا توجد مكالمة للرد عليها أو إنهائها");
        // Every refusal CallControl can return has its own sentence: a reader never sees the
        // protocol's word for a problem it cannot act on.
        String[] all = {
                CallControl.REFUSED_NUMBER, CallControl.REFUSED_PERMISSION, CallControl.REFUSED_SIM,
                CallControl.REFUSED_TELECOM, CallControl.REFUSED_SECURITY, CallControl.REFUSED_STATE,
        };
        for (int i = 0; i < all.length; i++) {
            for (int j = i + 1; j < all.length; j++) {
                check(!value(reason, all[i]).equals(value(reason, all[j])),
                        "refusals " + all[i] + " and " + all[j] + " read the same");
            }
        }
        System.out.println("CallReasonTest: ok");
    }

    private static Method method() {
        try {
            Method m = CallControl.class.getDeclaredMethod("reason", String.class);
            m.setAccessible(true);
            return m;
        } catch (NoSuchMethodException e) {
            throw new AssertionError("CallControl.reason(String) is gone", e);
        }
    }

    private static String value(Method m, String refusal) {
        try {
            return (String) m.invoke(null, refusal);
        } catch (ReflectiveOperationException e) {
            throw new AssertionError("cannot call CallControl.reason", e);
        }
    }

    private static void expect(Method m, String refusal, String text) {
        check(text.equals(value(m, refusal)), refusal + " does not read as expected");
    }

    private static void check(boolean ok, String what) {
        if (!ok) throw new AssertionError(what);
    }
}
