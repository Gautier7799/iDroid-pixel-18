// SPDX-License-Identifier: GPL-3.0-or-later
package dev.gautier7799.pixdroid;

import android.content.Context;

import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;

/**
 * The phone's own lock screen: SpringBoard's SBDontLockEver, which `fwprep data` writes (or does
 * not) into the Data volume it makes, and which this sets at every boot so that a volume made
 * before follows the setting too.
 *
 * With SBDontLockEver the boot ends at the Home Screen, the screen never sleeps and the side
 * button does not lock: the phone is a window on an Android device, whose keyguard is the one the
 * user sees. Without it SpringBoard's lock screen is its own - the clock, the date, the wallpaper
 * and the notifications of the firmware - and the side button locks and wakes it.
 *
 * It is a managed preference of the user, in the file a configuration profile would leave, not in
 * com.apple.springboard.plist, which SpringBoard rewrites. Nothing here touches Android's own
 * keyguard, PIN or fingerprint: this is the guest's screen, and Android's stays as it is.
 */
final class GuestLockScreen {

    static final String ENABLED = "iphone_lock_screen";

    /** Where the managed preferences of the guest's user are, under the root. */
    static final String PLIST = "private/var/Managed Preferences/mobile/com.apple.springboard.plist";

    static final String KEY = "SBDontLockEver";

    private GuestLockScreen() { }

    /** Whether the user wants the phone's lock screen: on unless they turned it off. */
    static boolean enabled(Context c) {
        return c.getSharedPreferences("panel", Context.MODE_PRIVATE).getBoolean(ENABLED, true);
    }

    /**
     * The plist with SBDontLockEver set to what the user wants, or null when the text is not a
     * plist dict this understands. `want` false is the Home-Screen boot: the key is added when it
     * is not there. `want` true is the lock screen: the key and its value are taken out.
     */
    static String plist(String text, boolean want) {
        int close = text.lastIndexOf("</dict>");
        if (close < 0 || !text.contains("<dict>")) return null;
        String key = "<key>" + KEY + "</key>";
        int at = text.indexOf(key);
        if (!want) {
            if (at >= 0) return text;
            return text.substring(0, close) + "\t" + key + "\n\t<true/>\n" + text.substring(close);
        }
        if (at < 0) return text;
        int end = valueEnd(text, at + key.length());
        if (end < 0) return null;
        return text.substring(0, at) + text.substring(end);
    }

    /** Where the element after a key ends, whitespace included; -1 for what is not understood. */
    private static int valueEnd(String text, int from) {
        int i = from;
        while (i < text.length() && Character.isWhitespace(text.charAt(i))) i++;
        String rest = text.substring(i);
        for (String element : new String[] {"<true/>", "<false/>", "<real/>"}) {
            if (rest.startsWith(element)) return i + element.length();
        }
        for (String tag : new String[] {"string", "integer", "real", "date", "data"}) {
            String open = "<" + tag + ">";
            String shut = "</" + tag + ">";
            if (!rest.startsWith(open)) continue;
            int end = rest.indexOf(shut);
            return end < 0 ? -1 : i + end + shut.length();
        }
        return -1;
    }

    /**
     * Sets the guest's lock screen as the user wants it. Returns whether the file changed; a root
     * without the file is left alone (fwprep writes it when it makes the Data volume).
     */
    static boolean apply(File root, boolean want) {
        File f = new File(root, PLIST);
        if (!f.isFile()) return false;
        try {
            String text = new String(Files.readAllBytes(f.toPath()), StandardCharsets.UTF_8);
            String fresh = plist(text, want);
            if (fresh == null) {
                android.util.Log.w("Pixdroid", "cannot read " + f + ": the lock screen stays as it is");
                return false;
            }
            if (fresh.equals(text)) return false;
            File next = new File(f.getPath() + ".new");
            try (OutputStream out = new FileOutputStream(next)) {
                out.write(fresh.getBytes(StandardCharsets.UTF_8));
            }
            next.setReadable(true, false);
            if (!next.renameTo(f)) throw new IOException("cannot put " + f + " in place");
            return true;
        } catch (IOException e) {
            android.util.Log.w("Pixdroid", "cannot set the guest's lock screen", e);
            return false;
        }
    }
}
