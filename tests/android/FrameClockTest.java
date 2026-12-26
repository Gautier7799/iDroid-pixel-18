// SPDX-License-Identifier: GPL-3.0-or-later
package dev.gautier7799.pixdroid;

public final class FrameClockTest {
    public static void main(String[] args) {
        // No surface: nothing to draw on.
        if (FrameClock.wanted(false, false, false, false, 0, 3000)) throw new AssertionError("hidden");
        if (FrameClock.wanted(false, true, true, true, 0, 3000)) throw new AssertionError("hidden, fading");

        // Waiting for iOS: the tick is what reads the deadline.
        if (!FrameClock.wanted(true, false, false, false, 0, 3000)) throw new AssertionError("waiting");
        if (!FrameClock.wanted(true, false, true, false, 9000, 3000)) throw new AssertionError("waiting, story over");

        // The boot animation: its story, then its fade, then nothing.
        if (!FrameClock.wanted(true, true, true, false, 0, 3000)) throw new AssertionError("intro");
        if (!FrameClock.wanted(true, true, true, false, 2999, 3000)) throw new AssertionError("intro's last ms");
        if (FrameClock.wanted(true, true, true, false, 3000, 3000)) throw new AssertionError("intro done");
        if (!FrameClock.wanted(true, true, true, true, 5000, 3000)) throw new AssertionError("fading");

        // iOS up, nothing moving: the case a session sits in, and the one that must stop.
        if (FrameClock.wanted(true, true, false, false, 0, 3000)) throw new AssertionError("idle");
        if (FrameClock.wanted(true, true, true, false, 600000, 3000)) throw new AssertionError("idle, long up");
    }
}
