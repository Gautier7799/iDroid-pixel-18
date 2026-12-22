// SPDX-License-Identifier: GPL-3.0-or-later

package dev.gautier7799.pixdroid;

import java.util.LinkedHashMap;
import java.util.Map;

/**
 * One Android notification, as the guest's daemon reads it: the text a person sees, never the
 * extras, the action replies or the remote-input data. A notification is identified by its
 * {@code key}, which is the package, the id and the tag Android gave it, so a notification that
 * is updated replaces the one before it.
 */
final class NotifyRecord {
    static final String NAME = "notify-v1";
    static final String VERSION = NAME;

    String key = "";        // package|id|tag
    String pkg = "";        // com.whatsapp
    String app = "";        // WhatsApp, as Android labels it
    String title = "";
    String text = "";
    long when;              // epoch milliseconds
    String category = "";   // Android's Notification.category, may be empty
    int priority;           // Android's Notification.priority, -2..2
    boolean ongoing;

    String encode() {
        Map<String, String> fields = new LinkedHashMap<>();
        fields.put("key", key);
        fields.put("pkg", pkg);
        fields.put("app", app);
        fields.put("title", title);
        fields.put("text", text);
        fields.put("when", Long.toString(when));
        fields.put("cat", category);
        fields.put("pri", Integer.toString(priority));
        fields.put("ongoing", ongoing ? "1" : "0");
        StringBuilder out = new StringBuilder(VERSION).append('\n');
        for (Map.Entry<String, String> field : fields.entrySet())
            out.append(field.getKey()).append('=').append(escape(field.getValue())).append('\n');
        return out.toString();
    }

    /** Reads what {@link #encode()} wrote; null when the text is not one of ours. */
    static NotifyRecord decode(String text) {
        if (text == null) return null;
        Map<String, String> fields = new LinkedHashMap<>();
        boolean version = false;
        for (String line : text.split("\n", -1)) {
            if (line.isEmpty()) continue;
            if (line.equals(VERSION)) { version = true; continue; }
            int at = line.indexOf('=');
            if (at <= 0) continue;
            fields.put(line.substring(0, at).trim(), unescape(line.substring(at + 1)));
        }
        if (!version) return null;
        NotifyRecord record = new NotifyRecord();
        record.key = value(fields, "key", "");
        record.pkg = value(fields, "pkg", "");
        record.app = value(fields, "app", "");
        record.title = value(fields, "title", "");
        record.text = value(fields, "text", "");
        record.when = number(fields, "when", 0);
        record.category = value(fields, "cat", "");
        record.priority = (int) number(fields, "pri", 0);
        record.ongoing = "1".equals(value(fields, "ongoing", "0"));
        return record;
    }

    /** True when the two show the same thing: a redraw of it is not a new notification. */
    boolean sameAs(NotifyRecord other) {
        if (other == null) return false;
        return when == other.when
                && priority == other.priority
                && ongoing == other.ongoing
                && title.equals(other.title)
                && text.equals(other.text)
                && app.equals(other.app)
                && pkg.equals(other.pkg)
                && category.equals(other.category);
    }

    /**
     * The bridge's own escaping, as guest/bridge/idld_text.h reads it: a percent, a newline and a
     * carriage return are the three a value cannot hold, and nothing else is touched.
     */
    static String escape(String value) {
        if (value == null) return "";
        StringBuilder out = new StringBuilder(value.length());
        for (int i = 0; i < value.length(); ++i) {
            char c = value.charAt(i);
            if (c == '%') out.append("%25");
            else if (c == '\n') out.append("%0A");
            else if (c == '\r') out.append("%0D");
            else out.append(c);
        }
        return out.toString();
    }

    static String unescape(String value) {
        if (value == null || value.indexOf('%') < 0) return value == null ? "" : value;
        StringBuilder out = new StringBuilder(value.length());
        for (int i = 0; i < value.length(); ++i) {
            char c = value.charAt(i);
            if (c == '%' && i + 2 < value.length()) {
                String code = value.substring(i + 1, i + 3);
                if (code.equals("25")) { out.append('%'); i += 2; continue; }
                if (code.equals("0A")) { out.append('\n'); i += 2; continue; }
                if (code.equals("0D")) { out.append('\r'); i += 2; continue; }
            }
            out.append(c);
        }
        return out.toString();
    }

    private static String value(Map<String, String> fields, String name, String fallback) {
        String found = fields.get(name);
        return found == null ? fallback : found;
    }

    private static long number(Map<String, String> fields, String name, long fallback) {
        try {
            return Long.parseLong(value(fields, name, Long.toString(fallback)).trim());
        } catch (NumberFormatException e) {
            return fallback;
        }
    }
}
