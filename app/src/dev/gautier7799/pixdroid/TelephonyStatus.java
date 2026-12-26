// SPDX-License-Identifier: GPL-3.0-or-later

package dev.gautier7799.pixdroid;

import java.util.LinkedHashMap;
import java.util.Map;

/**
 * The phone's telephony as the guest reads it: one text file beside the root ({@value #NAME}),
 * written by {@link TelephonyStatusLink} from Android's own {@code TelephonyManager} and read by the
 * guest's daemons.
 *
 * Nothing here identifies the subscriber: no phone number, no subscriber or device id, no
 * contacts. The carrier's name, the network's state and the signal's strength are all it
 * carries, and an unread value is written as unknown rather than guessed.
 */
final class TelephonyStatus {
    static final String NAME = "telephony-v1";
    static final String VERSION = "v1";

    static final String UNKNOWN = "unknown";

    String sim = UNKNOWN;         // absent, pin_required, pin_blocked, ... or ready
    String carrier = "";          // the SIM's own name, else the network's
    String mcc = "";
    String mnc = "";
    String data = UNKNOWN;        // connected, connecting, suspended, disconnected
    String dataType = UNKNOWN;    // LTE, NR, HSPA, ...
    String voiceType = UNKNOWN;
    int bars = -1;                // 0..4, -1 when Android reports no strength
    int dbm = -1;                 // dBm of the strongest cell, -1 when unknown
    boolean roaming;
    boolean airplane;
    int subscriptions;            // active SIM subscriptions (a phone's eSIM counts)
    long updated;                 // epoch milliseconds of the reading

    /** The file's contents: the version, then one {@code key=value} per line. */
    String encode() {
        Map<String, String> fields = new LinkedHashMap<>();
        fields.put("sim", sim);
        fields.put("carrier", carrier);
        fields.put("mcc", mcc);
        fields.put("mnc", mnc);
        fields.put("data", data);
        fields.put("data_type", dataType);
        fields.put("voice_type", voiceType);
        fields.put("bars", Integer.toString(bars));
        fields.put("dbm", Integer.toString(dbm));
        fields.put("roaming", roaming ? "1" : "0");
        fields.put("airplane", airplane ? "1" : "0");
        fields.put("subs", Integer.toString(subscriptions));
        fields.put("ts", Long.toString(updated));
        StringBuilder out = new StringBuilder(VERSION).append('\n');
        for (Map.Entry<String, String> field : fields.entrySet())
            out.append(field.getKey()).append('=').append(escape(field.getValue())).append('\n');
        return out.toString();
    }

    /**
     * Reads what {@link #encode()} wrote. A key this build does not know is ignored, so a newer
     * writer does not make an older reader fail; a value that does not parse keeps its default.
     */
    static TelephonyStatus decode(String text) {
        TelephonyStatus status = new TelephonyStatus();
        if (text == null) return status;
        Map<String, String> fields = new LinkedHashMap<>();
        for (String line : text.split("\n", -1)) {
            if (line.isEmpty() || line.equals(VERSION)) continue;
            int at = line.indexOf('=');
            if (at <= 0) continue;
            fields.put(line.substring(0, at).trim(), unescape(line.substring(at + 1).trim()));
        }
        status.sim = value(fields, "sim", UNKNOWN);
        status.carrier = value(fields, "carrier", "");
        status.mcc = value(fields, "mcc", "");
        status.mnc = value(fields, "mnc", "");
        status.data = value(fields, "data", UNKNOWN);
        status.dataType = value(fields, "data_type", UNKNOWN);
        status.voiceType = value(fields, "voice_type", UNKNOWN);
        status.bars = number(fields, "bars", -1, -1, 4);
        status.dbm = number(fields, "dbm", -1, -200, 0);
        status.roaming = number(fields, "roaming", 0, 0, 1) == 1;
        status.airplane = number(fields, "airplane", 0, 0, 1) == 1;
        status.subscriptions = number(fields, "subs", 0, 0, 16);
        status.updated = number(fields, "ts", 0, 0, Long.MAX_VALUE);
        return status;
    }

    /** One line, so a carrier's own newline cannot forge a field. */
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

    private static int number(Map<String, String> fields, String key, int fallback, int min, int max) {
        String found = fields.get(key);
        if (found == null) return fallback;
        try {
            int parsed = Integer.parseInt(found);
            return parsed < min || parsed > max ? fallback : parsed;
        } catch (NumberFormatException notANumber) {
            return fallback;
        }
    }

    private static long number(Map<String, String> fields, String key, long fallback, long min, long max) {
        String found = fields.get(key);
        if (found == null) return fallback;
        try {
            long parsed = Long.parseLong(found);
            return parsed < min || parsed > max ? fallback : parsed;
        } catch (NumberFormatException notANumber) {
            return fallback;
        }
    }
}
