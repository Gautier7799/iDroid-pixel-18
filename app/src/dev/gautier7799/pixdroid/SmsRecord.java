// SPDX-License-Identifier: GPL-3.0-or-later

package dev.gautier7799.pixdroid;

import java.util.LinkedHashMap;
import java.util.Map;

/**
 * One text message, as the guest and the phone exchange it: a file of its own under
 * {@code sms-in/} (a message the phone received) or {@code sms-sent/} (the answer to a message
 * the guest asked to send), written whole and renamed into place.
 *
 * The body is the message itself: it is never logged, and the file that carries it is private to
 * this app until the guest's daemon reads and removes it.
 */
final class SmsRecord {
    static final String NAME = "sms-v1";
    static final String VERSION = "v1";

    static final String INBOX = "sms-in";
    static final String OUTBOX = "sms-out";
    static final String SENT = "sms-sent";

    String direction = "in";     // in: the phone received it, out: the guest asked to send it
    long id;                     // Android's message id, 0 when it has none yet
    String address = "";
    String body = "";
    long timestamp;              // epoch milliseconds
    // received, pending, submitted, sent, delivered, failed: the last three are what the
    // network reported back, not what this app hoped for when it handed the message over.
    String state = "received";
    String uuid = "";            // the guest's name for a request; "in-<id>" for a message received
    String reason = "";          // why a send failed, in the radio's words: no number, no body

    String encode() {
        Map<String, String> fields = new LinkedHashMap<>();
        fields.put("dir", direction);
        fields.put("id", Long.toString(id));
        fields.put("addr", address);
        fields.put("body", body);
        fields.put("ts", Long.toString(timestamp));
        fields.put("state", state);
        fields.put("uuid", uuid);
        fields.put("reason", reason);
        StringBuilder out = new StringBuilder(VERSION).append('\n');
        for (Map.Entry<String, String> field : fields.entrySet())
            out.append(field.getKey()).append('=').append(escape(field.getValue())).append('\n');
        return out.toString();
    }

    /** Reads what {@link #encode()} wrote; null when the text is not one of ours. */
    static SmsRecord decode(String text) {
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
        SmsRecord record = new SmsRecord();
        record.direction = value(fields, "dir", "in");
        record.id = number(fields, "id", 0);
        record.address = value(fields, "addr", "");
        record.body = value(fields, "body", "");
        record.timestamp = number(fields, "ts", 0);
        record.state = value(fields, "state", "received");
        record.uuid = value(fields, "uuid", "");
        record.reason = value(fields, "reason", "");
        return record;
    }

    /** A newline in a body must not become a field of its own; a percent survives as itself. */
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
                String hex = value.substring(i + 1, i + 3);
                if (hex.equals("25")) { out.append('%'); i += 2; continue; }
                if (hex.equals("0A")) { out.append('\n'); i += 2; continue; }
                if (hex.equals("0D")) { out.append('\r'); i += 2; continue; }
            }
            out.append(c);
        }
        return out.toString();
    }

    private static String value(Map<String, String> fields, String key, String fallback) {
        String found = fields.get(key);
        return found == null || found.isEmpty() ? fallback : found;
    }

    private static long number(Map<String, String> fields, String key, long fallback) {
        String found = fields.get(key);
        if (found == null) return fallback;
        try {
            long parsed = Long.parseLong(found.trim());
            return parsed < 0 ? fallback : parsed;
        } catch (NumberFormatException notANumber) {
            return fallback;
        }
    }
}
