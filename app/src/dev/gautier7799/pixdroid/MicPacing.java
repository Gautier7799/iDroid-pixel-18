// SPDX-License-Identifier: GPL-3.0-or-later

package dev.gautier7799.pixdroid;

/**
 * How long the microphone's loop rests after a read that had no samples (MicLink).
 *
 * A recorder that is open but has nothing to give (a listening UI at rest, the guest between
 * two recordings) returns nothing at once, and the loop then polls: at 5 ms that is 200 wakes
 * a second on a big core for silence. A few short rests keep a gap inside speech from adding
 * latency; past them the loop is clearly idle and rests longer, and the first samples bring
 * it back to the short one.
 */
final class MicPacing {
    static final int BUSY_MS = 5;
    static final int IDLE_MS = 20;
    /** Empty reads, in a row, before the loop treats the silence as idle rather than a gap. */
    static final int GAP_READS = 3;

    static int restMs(int emptyReads) {
        return emptyReads < GAP_READS ? BUSY_MS : IDLE_MS;
    }

    private MicPacing() {}
}
