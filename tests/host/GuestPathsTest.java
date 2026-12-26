// SPDX-License-Identifier: GPL-3.0-or-later
package dev.gautier7799.pixdroid;

public final class GuestPathsTest {
    static void is(String actual, String expected) {
        if (!actual.equals(expected)) throw new AssertionError(actual + " != " + expected);
    }

    public static void main(String[] args) {
        // What guest/installer/idroid-installd.m and guest/share/main.m open.
        is(GuestPaths.INBOX, "root/private/var/mobile/Media/iDroidInbox");
        is(GuestPaths.SHARE, "iDroidShare");
        is(GuestPaths.TRANSACTIONS, "root/private/var/mobile/Library/iDroidInstallTransactions");
        // What guest/sms/sms_record.h reads, and what SmsLink writes for it.
        is(GuestPaths.SMS, "root/private/var/mobile/Library/iDroidSms");
        // What scripts/build-audio.sh makes and coreaudiod loads.
        is(GuestPaths.AUDIO_DRIVER, "iDroidAudio.driver");
        // The app's own name never leaks into them.
        for (String p : new String[]{GuestPaths.INBOX, GuestPaths.SHARE,
                GuestPaths.TRANSACTIONS, GuestPaths.AUDIO_DRIVER, GuestPaths.SMS}) {
            if (p.contains("Pixdroid")) throw new AssertionError(p);
        }
    }
}
