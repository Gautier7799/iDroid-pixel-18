// SPDX-License-Identifier: GPL-3.0-or-later
package dev.gautier7799.pixdroid;

import java.io.File;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;

/**
 * The boot's trace: the step it died in, the exception that ended a step, what a child said as it
 * ended, and that none of it can grow without bound or fail a boot.
 */
public class BootTraceTest {

    public static void main(String[] args) throws IOException {
        int failures = 0;

        // A boot that ended every step it began: nothing is left open.
        File dir = Files.createTempDirectory("trace").toFile();
        BootTrace.start(dir, "pid 1");
        BootTrace.begin("links");
        BootTrace.end("links");
        BootTrace.begin("gpu");
        BootTrace.end("gpu");
        failures += check("a finished boot leaves no step open", BootTrace.lastUnfinished(dir) == null, "");

        // The step that began and never ended is the one the process died in.
        BootTrace.begin("video");
        failures += check("the step that never ended is the last one",
                "video".equals(BootTrace.lastUnfinished(dir)), "");
        // A second process reads the same file: it names the step the first died in.
        BootTrace.start(dir, "pid 2");
        String all = read(dir);
        failures += check("the next start names the step it died in", all.contains("after=video"), all);

        // Nested steps close innermost first; an outer one left open is still the answer.
        File nested = Files.createTempDirectory("nested").toFile();
        BootTrace.dir(nested);
        BootTrace.begin("boot");
        BootTrace.begin("gpu");
        BootTrace.end("gpu");
        failures += check("the outer step is open", "boot".equals(BootTrace.lastUnfinished(nested)), "");
        BootTrace.end("boot");
        failures += check("closing it leaves nothing open", BootTrace.lastUnfinished(nested) == null, "");

        // An exception: its class, its message and its frames are all in the file.
        File thrown = Files.createTempDirectory("thrown").toFile();
        BootTrace.dir(thrown);
        IllegalStateException boom = new IllegalStateException("no root");
        BootTrace.fail("install", boom);
        String text = read(thrown);
        failures += check("the exception is named", text.contains("java.lang.IllegalStateException"), text);
        failures += check("its message is kept", text.contains("no root"), text);
        failures += check("its frames are kept", text.contains("at dev.gautier7799.pixdroid."), text);
        failures += check("a step that threw is not left open", BootTrace.lastUnfinished(thrown) == null, "");

        // A cause is written under what it caused.
        File caused = Files.createTempDirectory("caused").toFile();
        BootTrace.dir(caused);
        BootTrace.fail("exec", new IOException("cannot start ikernel", new java.io.FileNotFoundException("libikernel.so")));
        String chain = read(caused);
        failures += check("the cause is kept", chain.contains("caused by java.io.FileNotFoundException"), chain);

        // An uncaught exception is marked as the process's death, after its stack.
        File died = Files.createTempDirectory("died").toFile();
        BootTrace.dir(died);
        BootTrace.crash("boot", new NullPointerException("panel"));
        String crash = read(died);
        failures += check("the death is written", crash.contains("event=died"), crash);
        failures += check("the death comes after the stack",
                crash.indexOf("event=died") > crash.indexOf("java.lang.NullPointerException"), crash);

        // Notes are kept as they are given.
        File noted = Files.createTempDirectory("noted").toFile();
        BootTrace.dir(noted);
        BootTrace.note("ikernel ended: status 1, launchd SIGSEGV");
        failures += check("a note is written", read(noted).contains("launchd SIGSEGV"), read(noted));

        // The file is bounded: a long one is rotated and the newest stays small.
        File big = Files.createTempDirectory("big").toFile();
        BootTrace.dir(big);
        String filler = new String(new char[1024]).replace('\0', 'x');
        for (int i = 0; i < 200; i++) BootTrace.note(filler);
        File file = BootTrace.file(big);
        failures += check("the file is rotated", new File(big, BootTrace.NAME + ".1").isFile(),
                "length " + file.length());
        failures += check("what is written stays bounded", file.length() <= BootTrace.LIMIT,
                "length " + file.length());

        // The summary is the tail, and never more than its limit.
        File tail = Files.createTempDirectory("tail").toFile();
        BootTrace.dir(tail);
        BootTrace.begin("first");
        BootTrace.end("first");
        for (int i = 0; i < 100; i++) BootTrace.note("line " + i);
        String summary = BootTrace.summary(tail);
        failures += check("the summary is the end", summary.contains("line 99"), summary);
        failures += check("the summary is bounded", summary.length() <= BootTrace.SUMMARY_BYTES,
                "length " + summary.length());
        failures += check("the summary starts later than the first step",
                !summary.contains("stage=first"), summary);

        // A trace that was never given a directory writes nothing and throws nothing.
        File none = Files.createTempDirectory("none").toFile();
        failures += check("no directory, no file", !BootTrace.file(none).exists(), "");

        if (failures != 0) {
            System.out.println("FAILED: " + failures);
            System.exit(1);
        }
        System.out.println("BootTraceTest passed");
    }

    private static String read(File dir) throws IOException {
        File file = BootTrace.file(dir);
        return file.isFile() ? new String(Files.readAllBytes(file.toPath()), StandardCharsets.UTF_8) : "";
    }

    private static int check(String what, boolean ok, String detail) {
        if (!ok) {
            System.out.println("  not: " + what + (detail.isEmpty() ? "" : "\n  " + detail));
            return 1;
        }
        return 0;
    }
}
