// SPDX-License-Identifier: GPL-3.0-or-later

package dev.gautier7799.pixdroid;

import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * What the phone has posted and not taken back, newest last, capped at {@link #MAX_KEPT}: the
 * guest's daemon asks for this after it connects, so a notification posted while it was away is
 * still there. Android repeats a notification as it changes (a message arrives in a conversation,
 * a progress bar moves), and a repeat of the same text is not a new notification.
 */
final class NotifyState {
    static final int MAX_KEPT = 64;

    private final int capacity;
    private final LinkedHashMap<String, NotifyRecord> kept = new LinkedHashMap<>();

    NotifyState() {
        this(MAX_KEPT);
    }

    NotifyState(int capacity) {
        this.capacity = Math.max(1, capacity);
    }

    /**
     * Keeps the record, replacing the one with its key.
     *
     * @return true when this is news to the guest, false when it repeats what was kept
     */
    boolean offer(NotifyRecord record) {
        if (record == null || record.key == null || record.key.isEmpty()) return false;
        NotifyRecord before = kept.remove(record.key);
        kept.put(record.key, record);
        while (kept.size() > capacity) {
            String oldest = kept.keySet().iterator().next();
            kept.remove(oldest);
        }
        return !record.sameAs(before);
    }

    /** @return true when the key was there to take back */
    boolean remove(String key) {
        if (key == null) return false;
        return kept.remove(key) != null;
    }

    /** Newest first: the order a banner stack shows. */
    List<NotifyRecord> recent() {
        List<NotifyRecord> records = new ArrayList<>(kept.values());
        Collections.reverse(records);
        return Collections.unmodifiableList(records);
    }

    int size() {
        return kept.size();
    }

    void clear() {
        kept.clear();
    }

    /** The state as one text, for a daemon that asks for everything at once. */
    String encodeAll() {
        StringBuilder out = new StringBuilder();
        for (Map.Entry<String, NotifyRecord> entry : kept.entrySet())
            out.append(entry.getValue().encode()).append('\n');
        return out.toString();
    }
}
