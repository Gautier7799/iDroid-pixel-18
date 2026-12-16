// SPDX-License-Identifier: GPL-3.0-or-later
package dev.gautier7799.pixdroid;

import java.io.File;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;

/** The guest's lock screen: what SBDontLockEver says, and what is left of the plist around it. */
public class GuestLockScreenTest {

    private static final String WITH = "<?xml version=\"1.0\" encoding=\"UTF-8\"?>\n"
            + "<plist version=\"1.0\">\n<dict>\n"
            + "\t<key>SBDisallowGlassTime</key>\n\t<true/>\n"
            + "\t<key>SBDontLockEver</key>\n\t<true/>\n"
            + "</dict>\n</plist>\n";

    private static final String WITHOUT = "<?xml version=\"1.0\" encoding=\"UTF-8\"?>\n"
            + "<plist version=\"1.0\">\n<dict>\n"
            + "\t<key>SBDisallowGlassTime</key>\n\t<true/>\n"
            + "</dict>\n</plist>\n";

    public static void main(String[] args) throws IOException {
        int failures = 0;

        // The lock screen wanted: the key and its value go, the rest of the dict stays.
        String wantLock = GuestLockScreen.plist(WITH, true);
        failures += check("the key is taken out", !wantLock.contains("SBDontLockEver"), wantLock);
        failures += check("the other preference stays", wantLock.contains("SBDisallowGlassTime"), wantLock);
        failures += check("the dict is whole", wantLock.contains("</dict>")
                && wantLock.indexOf("</dict>") > wantLock.indexOf("SBDisallowGlassTime"), wantLock);

        // A plist that has no key is left as it is.
        failures += check("a plist without the key is unchanged",
                GuestLockScreen.plist(WITHOUT, true).equals(WITHOUT), "");
        failures += check("a plist without the key gets it for the Home Screen",
                GuestLockScreen.plist(WITHOUT, false).contains("<key>SBDontLockEver</key>"), "");

        // Asking twice changes nothing the second time.
        String twice = GuestLockScreen.plist(wantLock, true);
        failures += check("the second ask changes nothing", twice.equals(wantLock), twice);

        // Something that is not a plist dict is refused rather than rewritten.
        failures += check("a binary or odd file is refused", GuestLockScreen.plist("bplist00", true) == null, "");

        // A file with a string value after the key is understood too.
        String withString = WITHOUT.replace("</dict>",
                "\t<key>SBDontLockEver</key>\n\t<string>no</string>\n</dict>");
        String out = GuestLockScreen.plist(withString, true);
        failures += check("a string value goes with its key", !out.contains("SBDontLockEver")
                && !out.contains("no"), out);

        // The file on disk: written where fwprep puts it, and only when it is there.
        File root = Files.createTempDirectory("lockroot").toFile();
        failures += check("a root without the file is left alone",
                !GuestLockScreen.apply(root, true), "");
        File dir = new File(root, GuestLockScreen.PLIST).getParentFile();
        if (!dir.isDirectory() && !dir.mkdirs()) throw new IOException("no " + dir);
        File plist = new File(root, GuestLockScreen.PLIST);
        Files.write(plist.toPath(), WITH.getBytes(StandardCharsets.UTF_8));
        failures += check("the file is changed", GuestLockScreen.apply(root, true), "");
        String text = new String(Files.readAllBytes(plist.toPath()), StandardCharsets.UTF_8);
        failures += check("the file no longer disables it", !text.contains("SBDontLockEver"), text);
        failures += check("a second boot changes nothing", !GuestLockScreen.apply(root, true), "");
        failures += check("turning it off writes it again", GuestLockScreen.apply(root, false), "");
        text = new String(Files.readAllBytes(plist.toPath()), StandardCharsets.UTF_8);
        failures += check("the file disables it again", text.contains("SBDontLockEver"), text);

        if (failures != 0) {
            System.out.println("FAILED: " + failures);
            System.exit(1);
        }
        System.out.println("GuestLockScreenTest passed");
    }

    private static int check(String what, boolean ok, String detail) {
        if (!ok) {
            System.out.println("  not: " + what + (detail.isEmpty() ? "" : "\n  " + detail));
            return 1;
        }
        return 0;
    }
}
