// SPDX-License-Identifier: GPL-3.0-or-later
package dev.gautier7799.pixdroid;

import java.util.List;

public final class NotifyStateTest {
    private static void check(boolean condition, String what) {
        if (!condition) throw new AssertionError(what);
    }

    private static NotifyRecord record(String key, String text, long when) {
        NotifyRecord record = new NotifyRecord();
        record.key = key;
        record.pkg = "com.example.chat";
        record.app = "Chat";
        record.title = "Ada";
        record.text = text;
        record.when = when;
        record.category = "msg";
        record.priority = 1;
        return record;
    }

    private static void roundTrip() {
        NotifyRecord sent = record("com.example.chat|7|tag", "line one\nline two = 2% done\r", 1766400000000L);
        sent.ongoing = true;
        NotifyRecord read = NotifyRecord.decode(sent.encode());
        check(read != null, "a record reads back");
        check(read.key.equals(sent.key), "key: " + read.key);
        check(read.pkg.equals(sent.pkg), "pkg");
        check(read.app.equals(sent.app), "app");
        check(read.title.equals(sent.title), "title");
        check(read.text.equals(sent.text), "text: " + read.text);
        check(read.when == sent.when, "when");
        check(read.category.equals(sent.category), "category");
        check(read.priority == sent.priority, "priority");
        check(read.ongoing, "ongoing");
        check(NotifyRecord.decode("not ours") == null, "garbage is not a record");
        check(NotifyRecord.decode(null) == null, "null is not a record");
    }

    private static void same() {
        NotifyRecord first = record("k", "hello", 10);
        check(first.sameAs(record("k", "hello", 10)), "same text is the same notification");
        check(!first.sameAs(record("k", "hello there", 10)), "changed text is news");
        check(!first.sameAs(null), "nothing is not the same");
    }

    private static void offerReplaces() {
        NotifyState state = new NotifyState(4);
        check(state.offer(record("k", "one", 1)), "first is news");
        check(!state.offer(record("k", "one", 1)), "a repeat is not news");
        check(state.offer(record("k", "two", 2)), "a changed notification is news");
        check(state.size() == 1, "replaced, not added: " + state.size());
        List<NotifyRecord> recent = state.recent();
        check(recent.size() == 1 && recent.get(0).text.equals("two"), "the newest text wins");
    }

    private static void capDropsOldest() {
        NotifyState state = new NotifyState(2);
        state.offer(record("a", "1", 1));
        state.offer(record("b", "2", 2));
        state.offer(record("c", "3", 3));
        check(state.size() == 2, "capped at two: " + state.size());
        List<NotifyRecord> recent = state.recent();
        check(recent.get(0).key.equals("c"), "newest first: " + recent.get(0).key);
        check(recent.get(1).key.equals("b"), "then the one before: " + recent.get(1).key);
    }

    private static void newestFirstAndRemoval() {
        NotifyState state = new NotifyState();
        state.offer(record("a", "1", 1));
        state.offer(record("b", "2", 2));
        List<NotifyRecord> recent = state.recent();
        check(recent.get(0).key.equals("b") && recent.get(1).key.equals("a"), "newest first");
        check(state.remove("b"), "b was there");
        check(!state.remove("b"), "b is gone");
        check(state.size() == 1 && state.recent().get(0).key.equals("a"), "a is left");
        check(!state.offer(record("", "no key", 3)), "a record without a key is dropped");
    }

    private static void encodeAll() {
        NotifyState state = new NotifyState();
        state.offer(record("a", "first", 1));
        state.offer(record("b", "second", 2));
        String all = state.encodeAll();
        int first = all.indexOf("notify-v1");
        int second = all.indexOf("notify-v1", first + 1);
        check(first >= 0 && second > first, "two records, oldest first");
        check(all.contains("text=first") && all.contains("text=second"), "both texts are there");
        state.clear();
        check(state.size() == 0 && state.encodeAll().isEmpty(), "cleared");
    }

    public static void main(String[] args) {
        roundTrip();
        same();
        offerReplaces();
        capDropsOldest();
        newestFirstAndRemoval();
        encodeAll();
        System.out.println("NotifyStateTest: ok");
    }
}
