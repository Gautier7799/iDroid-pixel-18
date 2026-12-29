// SPDX-License-Identifier: GPL-3.0-or-later

package dev.idroid.panel;

import android.view.Surface;

/**
 * The panel as another app's window sees it: the running panel and its link, and the three
 * things a host needs — where the picture lies on a surface it owns, whether the picture is
 * up, and how a touch on that surface reaches iOS.
 *
 * <p>{@link PanelView}, {@link PanelLink} and {@link DisplayLink} are this package's. The
 * host service lives in {@code dev.idroid.host} and reaches them only through this class, so
 * the panel's own classes stay as they are.
 */
public final class HostBridge {

    private static volatile PanelView panel;
    private static volatile PanelLink link;

    private HostBridge() {
    }

    /** Main thread, once the panel and its link exist. */
    public static void publish(PanelView view, PanelLink panelLink) {
        panel = view;
        link = panelLink;
    }

    /** Main thread, when that panel goes away. A newer panel is not cleared by an older one. */
    public static void clear(PanelView view) {
        if (panel == view) {
            panel = null;
            link = null;
        }
    }

    /** Whether a panel and its link are there to show. */
    public static boolean ready() {
        return panel != null && link != null && DisplayLink.LOADED;
    }

    /** The picture's size, width in the high half, height in the low, 0 where none came. */
    public static long frameSize() {
        return ready() ? DisplayLink.frameSize() : 0;
    }

    /**
     * Puts the picture on {@code surface}, a surface another app owns, fitted and centred:
     * all of it, as large as the surface allows. Returns {left, top, width, height} in that
     * surface's pixels, or null where there is no panel or no usable surface.
     */
    public static int[] attach(Surface surface, int surfaceWidth, int surfaceHeight) {
        PanelView view = panel;
        if (view == null || surface == null || !surface.isValid()
                || surfaceWidth <= 0 || surfaceHeight <= 0) {
            return null;
        }
        long size = DisplayLink.frameSize();
        int frameWidth = (int) (size >>> 32);
        int frameHeight = (int) (size & 0xffffffffL);
        if (frameWidth <= 0 || frameHeight <= 0) {
            // iOS has not said its shape yet: fill the surface, and attach again once it has.
            frameWidth = surfaceWidth;
            frameHeight = surfaceHeight;
        }
        float scale = Math.min((float) surfaceWidth / frameWidth,
                (float) surfaceHeight / frameHeight);
        int width = Math.round(frameWidth * scale);
        int height = Math.round(frameHeight * scale);
        int left = (surfaceWidth - width) / 2;
        int top = (surfaceHeight - height) / 2;
        DisplayLink.attachExternal(surface);
        DisplayLink.panelExternal(left, top, width, height, quarterTurns(view), true);
        return new int[]{left, top, width, height};
    }

    /** Takes the picture back to the phone's own window, or off all surfaces where it has none. */
    public static void detach() {
        PanelView view = panel;
        if (view == null) {
            return;
        }
        Surface own = view.getHolder() == null ? null : view.getHolder().getSurface();
        DisplayLink.detachExternal(own);
    }

    /** One finger of a touch, at u, v in [0..1] of the picture, as iOS' digitizer reports them. */
    public static void touch(int phase, int finger, float u, float v, long nanos) {
        PanelLink l = link;
        if (l == null) {
            return;
        }
        l.touch(nanos, finger, phase, clamp01(u), clamp01(v), false);
    }

    /** The picture's quarter turns from portrait, as the panel holds it. */
    static int quarterTurns(PanelView view) {
        return view.quarterTurnsForHost();
    }

    private static float clamp01(float value) {
        if (value < 0f) {
            return 0f;
        }
        if (value > 1f) {
            return 1f;
        }
        return Float.isNaN(value) ? 0f : value;
    }
}
