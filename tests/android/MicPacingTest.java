// SPDX-License-Identifier: GPL-3.0-or-later
package dev.gautier7799.pixdroid;

public final class MicPacingTest {
    public static void main(String[] args) {
        // A gap inside speech rests briefly.
        if (MicPacing.restMs(0) != MicPacing.BUSY_MS) throw new AssertionError(0);
        if (MicPacing.restMs(1) != MicPacing.BUSY_MS) throw new AssertionError(1);
        if (MicPacing.restMs(2) != MicPacing.BUSY_MS) throw new AssertionError(2);
        // Clear idle rests longer.
        if (MicPacing.restMs(3) != MicPacing.IDLE_MS) throw new AssertionError(3);
        if (MicPacing.restMs(1000) != MicPacing.IDLE_MS) throw new AssertionError(1000);
        // A read with samples resets it (MicLink passes 0).
        if (MicPacing.restMs(0) != MicPacing.BUSY_MS) throw new AssertionError("reset");
        if (MicPacing.IDLE_MS < MicPacing.BUSY_MS) throw new AssertionError("backoff backwards");
    }
}
