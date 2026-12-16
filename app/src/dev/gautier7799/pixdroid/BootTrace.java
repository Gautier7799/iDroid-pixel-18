// SPDX-License-Identifier: GPL-3.0-or-later

package dev.gautier7799.pixdroid;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.List;

/**
 * Where a boot went, in a file that outlives the process that booted.
 *
 * A boot is a sequence of steps in another program (ikernel, the GPU's host) and in native code
 * the JVM cannot catch: a crash there leaves the Java stack empty and the reason in a tombstone
 * only adb can read. So each step is written down before it begins, in a file beside the
 * firmware rather than in the cache, flushed and synced so the line is on the disk even when the
 * process dies inside the step it names. What the file then says is the step that never ended,
 * the exception that ended it with its stack, and the reason a child process gave for ending.
 *
 * It is written for the person with the phone, not for a debugger: {@link #summary} is what the
 * panel shows under "iOS did not start", and the archive LogShare makes carries the file itself.
 *
 * The class uses nothing of Android's, so the same code is what the host tests exercise.
 */
final class BootTrace {

    static final String NAME = "boot-trace.log";
    /** A file this long is rotated: two are kept, so a boot's beginning survives its end. */
    static final long LIMIT = 128 * 1024;
    static final int KEEP = 2;
    static final int SUMMARY_LINES = 40;
    static final int SUMMARY_BYTES = 4096;

    private static final Object LOCK = new Object();
    private static File dir;
    private static long started;

    private BootTrace() { }

    /** Where the trace goes: the app's own files, never the cache the system may clear. */
    static void dir(File d) {
        synchronized (LOCK) {
            dir = d;
            if (started == 0) started = System.currentTimeMillis();
        }
    }

    static File file(File d) {
        return new File(d, NAME);
    }

    /**
     * One line for this process: what it is, and the step the last one died inside. Called once
     * as the process starts; `process` carries what only Android knows (its pid).
     */
    static void start(File d, String process) {
        dir(d);
        String last = lastUnfinished(d);
        write("process", null, process + (last == null ? "" : " after=" + last));
    }

    static void begin(String stage) {
        write("begin", stage, null);
    }

    static void end(String stage) {
        write("end", stage, null);
    }

    /** The step that threw: its name, the exception, and every frame of its stack. */
    static void fail(String stage, Throwable t) {
        write("fail", stage, stack(t));
    }

    /** A process that ended on its own, with what it said: never a reason to stop the app. */
    static void note(String message) {
        write("note", null, message);
    }

    /**
     * The process is ending on an exception nothing caught. Written by the uncaught handler
     * before the system takes the process, so that the next start reads this line.
     */
    static void crash(String where, Throwable t) {
        write("fail", where, stack(t));
        write("died", where, null);
    }

    static String describe(Throwable t) {
        return t == null ? "null" : t.getClass().getName() + ": " + t.getMessage();
    }

    static String stack(Throwable t) {
        StringBuilder text = new StringBuilder(describe(t));
        for (StackTraceElement frame : t.getStackTrace()) text.append("\n\tat ").append(frame);
        for (Throwable cause = t.getCause(); cause != null; cause = cause.getCause()) {
            text.append("\ncaused by ").append(describe(cause));
            for (StackTraceElement frame : cause.getStackTrace()) text.append("\n\tat ").append(frame);
        }
        return text.toString();
    }

    /**
     * The step the file ends inside: one that began and never ended. Null when the last run
     * ended every step it began, which is what a boot that got somewhere looks like.
     */
    static String lastUnfinished(File d) {
        Deque<String> open = new ArrayDeque<>();
        for (String line : lines(file(d))) {
            String stage = field(line, "stage");
            if (stage == null) continue;
            if (line.contains(" event=begin ")) open.push(stage);
            else if (line.contains(" event=end ") || line.contains(" event=fail "))
                open.removeFirstOccurrence(stage);
        }
        return open.isEmpty() ? null : open.peek();
    }

    /** The end of the file, for the panel: what happened, in the order it happened. */
    static String summary(File d) {
        List<String> all = lines(file(d));
        int from = Math.max(0, all.size() - SUMMARY_LINES);
        StringBuilder text = new StringBuilder();
        for (int i = from; i < all.size(); i++) {
            if (text.length() > 0) text.append('\n');
            text.append(all.get(i));
        }
        return text.length() <= SUMMARY_BYTES ? text.toString()
                : text.substring(text.length() - SUMMARY_BYTES);
    }

    /** The value of `key=` in a line, up to the next space; null when the line has none. */
    static String field(String line, String key) {
        String needle = " " + key + "=";
        int at = line.indexOf(needle);
        if (at < 0) return null;
        int from = at + needle.length();
        int to = line.indexOf(' ', from);
        return to < 0 ? line.substring(from) : line.substring(from, to);
    }

    private static void write(String event, String stage, String detail) {
        File target;
        synchronized (LOCK) {
            if (dir == null) return;
            target = file(dir);
            rotate(target);
        }
        StringBuilder line = new StringBuilder()
                .append(Instant.now()).append(' ')
                .append('+').append(System.currentTimeMillis() - started).append("ms ")
                .append("thread=").append(Thread.currentThread().getName()).append(' ')
                .append("event=").append(event);
        if (stage != null) line.append(" stage=").append(stage);
        // A stack keeps its newlines, indented: the reader looks for " event=" and finds only
        // the line that began the event.
        if (detail != null) line.append(" detail=").append(detail.replace("\r\n", "\n").replace("\n", "\n\t"));
        line.append('\n');
        append(target, line.toString());
    }

    private static void append(File target, String line) {
        try (FileOutputStream out = new FileOutputStream(target, true)) {
            out.write(line.getBytes(StandardCharsets.UTF_8));
            out.flush();
            out.getFD().sync();  // a crash in the next line must not lose this one
        } catch (IOException e) {
            // Nothing to report it to: a trace that cannot be written must not fail a boot.
        }
    }

    private static void rotate(File target) {
        if (target.length() < LIMIT) return;
        for (int i = KEEP - 1; i >= 1; i--) {
            File from = new File(target.getPath() + "." + i);
            if (from.exists() && !from.renameTo(new File(target.getPath() + "." + (i + 1)))) return;
        }
        target.renameTo(new File(target.getPath() + ".1"));
    }

    private static List<String> lines(File f) {
        List<String> out = new ArrayList<>();
        if (f == null || !f.isFile()) return out;
        try (FileInputStream in = new FileInputStream(f)) {
            ByteArrayOutputStream bytes = new ByteArrayOutputStream();
            byte[] buf = new byte[8192];
            int n;
            while ((n = in.read(buf)) > 0) bytes.write(buf, 0, n);
            for (String line : new String(bytes.toByteArray(), StandardCharsets.UTF_8).split("\n")) {
                if (!line.isEmpty()) out.add(line);
            }
        } catch (IOException e) {
            // A file being written while it is read: what was read is what there is.
        }
        return out;
    }
}
