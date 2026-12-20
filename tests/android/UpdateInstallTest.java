// SPDX-License-Identifier: GPL-3.0-or-later

package dev.gautier7799.pixdroid;

/** What may be installed over the app: a newer APK, from the release's own file. */
public final class UpdateInstallTest {
    public static void main(String[] args) {
        if (!UpdateInstall.newer(10, 11)) throw new AssertionError("a newer version installs");
        if (UpdateInstall.newer(11, 11)) throw new AssertionError("the same version does not");
        if (UpdateInstall.newer(11, 10)) throw new AssertionError("an older version does not");

        String apk = "https://github.com/Gautier7799/iDroid-pixel-18/releases/download/"
                + "1.0-pixel8-linux/Pixdroid-61e1779.apk";
        if (!UpdateInstall.apkUrl(apk)) throw new AssertionError("the release's APK is installable");
        for (String other : new String[]{
                "https://github.com/Gautier7799/iDroid-pixel-18/releases/tag/1.0-pixel8-linux",
                "https://github.com/Gautier7799/iDroid-pixel-18/releases/latest",
                "http://example.com/Pixdroid.apk",
                "https://example.com/Pixdroid.apk.sha256",
                ""}) {
            if (UpdateInstall.apkUrl(other)) throw new AssertionError("not an APK: " + other);
        }
        if (UpdateInstall.apkUrl(null)) throw new AssertionError("not an APK: null");

        // STATUS_PENDING_USER_ACTION is -1: the user's confirmation comes before the outcome, and
        // the receiver must still be listening when the installer sends it.
        if (UpdateInstall.isFinal(-1))
            throw new AssertionError("the user's confirmation does not end the session");
        if (!UpdateInstall.isFinal(0)) throw new AssertionError("a successful install ends it");
        if (!UpdateInstall.isFinal(1)) throw new AssertionError("a failed install ends it");
        if (!UpdateInstall.isFinal(3)) throw new AssertionError("an aborted install ends it");
        System.out.println("UpdateInstallTest: ok");
    }
}
