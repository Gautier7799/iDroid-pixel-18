// SPDX-License-Identifier: GPL-3.0-or-later

package dev.gautier7799.pixdroid;

/**
 * The rules a text message follows between this app and the radio: which states may follow
 * which, which names may name a file of ours, and when a message's parts have all been
 * answered.
 *
 * The radio's reports arrive in whatever order the network gives them, and a report for one
 * part of a long message says nothing about the others. Both are decided here, away from
 * Android, so that a test can hold them against a sequence of reports.
 */
final class SmsState {
    static final String PENDING = "pending";      // the app wrote the answer, the radio has not seen it
    static final String SUBMITTED = "submitted";  // the radio took it, the network has not answered
    static final String SENT = "sent";            // the network took it
    static final String DELIVERED = "delivered";  // the recipient's handset got it
    static final String FAILED = "failed";

    /** A part the radio never answers for: the network gave up, or the app died mid-send. */
    static final long PART_TIMEOUT_MS = 180_000L;

    static final int MAX_NAME = 64;
    /** Ten parts of a concatenated message, which is the firmware's own limit. */
    static final int MAX_PARTS = 10;

    private SmsState() {}

    static boolean isFailure(String state) {
        return state != null && state.startsWith(FAILED);
    }

    static String failure(String reason) {
        return FAILED + ": " + (reason == null || reason.isEmpty() ? "generic" : reason);
    }

    /** The words after "failed: ", or the state itself when it is not a failure. */
    static String reasonOf(String state) {
        if (!isFailure(state)) return state == null ? "" : state;
        String reason = state.substring(FAILED.length());
        int at = reason.indexOf(": ");
        return at < 0 ? reason.trim() : reason.substring(at + 2).trim();
    }

    /**
     * How far along a message is: 0 written, 1 handed over, 2 taken by the network, 3 in the
     * recipient's handset. A failure is not on this line, it is off it.
     */
    static int rank(String state) {
        if (PENDING.equals(state)) return 0;
        if (SUBMITTED.equals(state)) return 1;
        if (SENT.equals(state)) return 2;
        if (DELIVERED.equals(state)) return 3;
        return -1;
    }

    /**
     * The state a record takes when the radio reports {@code wanted}. A report never moves a
     * message backwards: a "sent" that arrives after the handset acknowledged the message is a
     * late part of the same news, and a failure that arrives after the network took the message
     * is the report of a part the others carried.
     */
    static String advance(String current, String wanted) {
        if (wanted == null) return current;
        if (isFailure(current)) return current;  // a failure is where this message ended
        if (isFailure(wanted)) return rank(current) >= rank(SENT) ? current : wanted;
        return rank(wanted) > rank(current) ? wanted : current;
    }

    /**
     * Whether a name may name a file under {@code sms-in/}, {@code sms-out/} or
     * {@code sms-sent/}. The name of an answer arrives as a broadcast extra, so it is not
     * trusted: no separator, no {@code ..}, nothing that starts with the dot the taken and
     * temporary names use.
     */
    static boolean validName(String name) {
        if (name == null || name.isEmpty() || name.length() > MAX_NAME) return false;
        if (name.charAt(0) == '.') return false;
        if (name.contains("..")) return false;
        for (int i = 0; i < name.length(); ++i) {
            char c = name.charAt(i);
            boolean plain = (c >= 'a' && c <= 'z') || (c >= 'A' && c <= 'Z') || (c >= '0' && c <= '9')
                    || c == '-' || c == '_' || c == '.';
            if (!plain) return false;
        }
        return true;
    }

    /** The name a message the phone received is written under: its id and its date. */
    static String inboxName(long id, long date) {
        return id + "-" + date;
    }

    /**
     * Whether a failure is worth one more try. The radio's own refusals (a wrong number, the
     * short-message service's fixed-dialling rules, a missing permission) stay failed: sending
     * them again would fail again, and the guest would see the same failure twice.
     */
    static boolean retryable(String state) {
        String reason = reasonOf(state);
        return !("permission".equals(reason) || "fdn".equals(reason) || "address".equals(reason)
                || "empty".equals(reason) || "no radio".equals(reason));
    }

    /**
     * The parts of one message and what the radio said about each. A message is sent when every
     * part is, delivered when every part is, and failed as soon as one part is: a partial
     * success is not a success.
     */
    static final class Parts {
        final int total;
        private int answered;   // bit i: the radio reported part i
        private int delivered;  // bit i: part i was delivered
        private String failure = "";

        Parts(int total) {
            this.total = Math.max(1, Math.min(total, MAX_PARTS));
        }

        Parts(int total, int answered, int delivered, String failure) {
            this(total);
            this.answered = answered & mask(this.total);
            this.delivered = delivered & mask(this.total);
            this.failure = failure == null ? "" : failure;
        }

        int answeredMask() { return answered; }

        int deliveredMask() { return delivered; }

        String failureReason() { return failure; }

        /** One part's report. A part that has already been answered keeps its first answer. */
        void record(int part, String state, String reason) {
            if (part < 0 || part >= total) return;
            int bit = 1 << part;
            if (isFailure(state)) {
                if ((answered & bit) == 0) failure = reasonOf(state);
                answered |= bit;
                return;
            }
            answered |= bit;
            if (DELIVERED.equals(state)) delivered |= bit;
        }

        boolean complete() {
            return answered == mask(total);
        }

        /** The state of the whole message, from the parts answered so far. */
        String state() {
            if (!failure.isEmpty()) return failure(failure);
            if (!complete()) return SUBMITTED;
            return delivered == mask(total) ? DELIVERED : SENT;
        }

        private static int mask(int total) {
            return total >= 32 ? -1 : (1 << total) - 1;
        }
    }
}
