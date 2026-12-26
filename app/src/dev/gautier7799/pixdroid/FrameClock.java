// SPDX-License-Identifier: GPL-3.0-or-later

package dev.gautier7799.pixdroid;

/**
 * Whether the panel still needs a frame callback of its own (PanelView.keepMoving).
 *
 * Frames the guest sends draw themselves (PanelView.onFrame), and so do touches, the link's
 * changes and the surface's. A callback is for what moves without them: the boot animation,
 * its fade, and the wait for iOS to be up, whose deadline is only read where the callback
 * runs. Once iOS is up and the animation is over, nothing moves by itself, and a callback at
 * the screen's rate (120 Hz on a Pixel 8) would draw nothing 120 times a second, all the
 * while holding the main thread and the display awake.
 */
final class FrameClock {
    /**
     * @param visible       the panel has a surface to draw on
     * @param iosUp         iOS is up (PanelView.up)
     * @param splashStarted the boot animation has started
     * @param fading        its fade has begun and not finished
     * @param splashAgeMs   how long ago it started, 0 before
     * @param introMs       how long its story runs
     */
    static boolean wanted(boolean visible, boolean iosUp, boolean splashStarted,
                          boolean fading, long splashAgeMs, long introMs) {
        if (!visible) return false;
        if (!iosUp) return true;  // the tick is what notices the deadline pass
        return splashStarted && (fading || splashAgeMs < introMs);
    }

    private FrameClock() {}
}
