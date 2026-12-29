// SPDX-License-Identifier: GPL-3.0-or-later

package dev.gautier7799.pixdroid;

import android.os.Build;
import android.view.Display;
import android.view.Surface;
import android.view.SurfaceControl;
import android.view.SurfaceView;

/**
 * The panel's pictures with no copy (app/jni/display.c, kernel/display_link.h): the buffers the
 * GPU drew them into, set on a layer over the panel's view. Where the device or the system
 * has none of it (no library, Android before 10), nothing here does anything and the panel
 * shows the frames the panel link brings.
 */
final class DisplayLink {
    // The native display presents one panel. A previous Activity can destroy its surface
    // after the replacement has attached (for example after installing an update).
    private static volatile PanelView owner;

    /** The picture lies on a surface another app owns: the panel's own layout cannot move it. */
    private static boolean external;

    /** Whether this device has it. */
    static final boolean LOADED = load();

    private static boolean load() {
        try {
            System.loadLibrary("idroidpanel");
            return true;
        } catch (Throwable t) {
            return false;
        }
    }

    /** The surface the layer lies on, or null when there is none. */
    static synchronized void surface(PanelView view, Surface surface) {
        surface(view, view, surface);
    }

    /**
     * The surface the layer lies on, drawn by target: the panel's own view, or another
     * SurfaceView that shows the panel elsewhere (an external display). The panel view stays
     * the owner either way; the layer's parent is the target's, so it lands on that display.
     */
    static synchronized void surface(PanelView view, SurfaceView target, Surface surface) {
        if (external) return;  // the picture lies on another app's surface: leave it there
        if (!LOADED || (surface == null && owner != view)) return;
        owner = surface == null ? null : view;
        // The canvas buffer can still be cropped to the cover screen after unfolding.
        // Parent the GPU layer to the target view alongside the canvas, not inside that crop.
        SurfaceControl parent = surface != null && target != null && Build.VERSION.SDK_INT >= 34
                ? target.getSurfaceControl() : null;
        setSurface(surface, parent != null && parent.isValid() ? parent : null);
    }

    /** The panel's rectangle on that surface, its quarter-turn rotation from portrait, and whether it is on. */
    static synchronized void panel(PanelView view, int left, int top, int width, int height,
                                   int quarterTurns, boolean on) {
        if (external) return;  // the host chose that surface's rectangle, not this view
        if (view == owner) setPanel(left, top, width, height, quarterTurns, on);
    }

    /**
     * Puts the picture on a surface another app owns (a launcher hosting iOS in its own
     * window). The panel view keeps drawing; only where the layer lies changes, so its own
     * window shows nothing until {@link #detachExternal}.
     */
    static synchronized void attachExternal(Surface surface) {
        if (!LOADED || surface == null || !surface.isValid()) return;
        external = true;
        setSurface(surface, null);
    }

    /** The picture's rectangle on that other app's surface, which that app's size decides. */
    static synchronized void panelExternal(int left, int top, int width, int height,
                                           int quarterTurns, boolean on) {
        if (external) setPanel(left, top, width, height, quarterTurns, on);
    }

    /** Gives the layer back to the panel's own view's surface, or to none where it has none. */
    static synchronized void detachExternal(Surface own) {
        if (!external) return;
        external = false;
        setSurface(own != null && own.isValid() ? own : null, null);
    }

    /** Whether the picture lies on another app's surface. */
    static synchronized boolean isExternal() {
        return external;
    }

    /** How much the layer shows, from 0 (hidden: what is under it shows) to 1. */
    static synchronized void alpha(PanelView view, float alpha) {
        if (view == owner) setAlpha(alpha);
    }

    /** Hardware cursor overlay pixels (RGBA8888). */
    static synchronized void cursorImage(PanelView view, int width, int height, byte[] rgba) {
        if (LOADED && view == owner) setCursorImage(width, height, rgba);
    }

    /** Hardware cursor overlay rectangle in panel pixels and whether it shows. */
    static synchronized void cursorPos(
            PanelView view, int x, int y, int w, int h, int panelW, int panelH, boolean visible) {
        if (LOADED && view == owner) setCursorPos(x, y, w, h, panelW, panelH, visible);
    }

    /**
     * Whether a system listens at the panel link's Unix socket at path (Kernel.panelAnswers),
     * found without waiting. Only where the library is loaded.
     */
    static boolean listening(String path) {
        return LOADED && listeningNative(path);
    }

    /** How many frames the layer has been given, all told (0 where there is no layer). */
    static long frames() {
        return LOADED ? frameCount() : 0;
    }

    /**
     * The size of the picture the host's frames carry, as the last one said it: width in the
     * high half of the long, height in the low, 0 where none has come. Under hardware rendering
     * no frame reaches the panel's bitmap, so this is where its layout learns the panel's shape.
     */
    static long frameSize() {
        return LOADED ? frameSizeNative() : 0;
    }

    /** Whether the layer currently has a committed frame shown on SurfaceFlinger. */
    static synchronized boolean onScreen(PanelView view) {
        return LOADED && view == owner && onScreenNative();
    }

    // A library can load and still lack a method its build predates; asking once is enough.
    private static volatile boolean rateUnavailable;

    /** The physical display's live presented refresh rate (bounded by its active mode), for ADPF targets. */
    static void displayRefreshRate(int displayId, float modeHz, float liveHz, boolean capped) {
        if (!LOADED || rateUnavailable || (modeHz <= 0f && liveHz <= 0f)) return;
        try {
            setDisplayRefreshRate(displayId, modeHz, liveHz, capped);
        } catch (UnsatisfiedLinkError e) {
            // The panel keeps the rate the system gave it, and the app still starts.
            rateUnavailable = true;
        }
    }

    /**
     * Called from the link's thread when the pictures' size is new (its first, or another);
     * the panel lays out again by it. The main thread's, where there is one to post to.
     */
    private static void onFrameSize() {
        PanelView view = owner;
        if (view != null) view.post(view::layoutByFrameSize);
    }

    /** Called when the layer's first frame transaction completes on SurfaceFlinger. */
    private static void onLayerShown() {
        PanelView view = owner;
        if (view != null) view.post(view::onLayerShown);
    }

    /** How many pictures a second the layer gets at most: what it asks the screen to refresh at. */
    static synchronized void frameRate(PanelView view, float hz) {
        if (view == owner) setFrameRate(hz);
    }

    static synchronized void press(PanelView view, int guestHz) {
        if (view != owner || Build.VERSION.SDK_INT < 31) return;
        Display d = view.getDisplay();
        onPress(ScrollPacing.retouchPeriodNanos(guestHz, d == null ? 0 : d.getRefreshRate()));
    }

    private static native void onPress(long periodNanos);

    /** Renewed as the finger moves. Only wait for a commit when the two clocks match. */
    static synchronized void drag(PanelView view, int guestHz) {
        if (view != owner || Build.VERSION.SDK_INT < 31) return;
        Display d = view.getDisplay();
        float hz = d == null ? 0 : d.getRefreshRate();
        setPacing(ScrollPacing.dragWaitNanos(guestHz, hz), ScrollPacing.STOPPED_MS * 1_000_000L, true);
    }

    /** No end-of-scroll event on the link. Cover the fast part after a flick. */
    static synchronized void fling(PanelView view, boolean start) {
        if (view != owner || Build.VERSION.SDK_INT < 31) return;
        Display d = start ? view.getDisplay() : null;
        // Use the screen's rate at lift, not the guest's (which can be higher).
        long period = d == null ? 0 : Math.round(1e9 / Math.max(60, d.getRefreshRate()));
        setPacing(period, 1_250_000_000L, false);
    }

    private static native void setPacing(long periodNanos, long durationNanos, boolean drag);

    private static native void setSurface(Surface surface, SurfaceControl parent);

    private static native void setFrameRate(float hz);

    private static native void setAlpha(float alpha);

    private static native long frameCount();

    private static native long frameSizeNative();

    private static native boolean onScreenNative();

    private static native boolean listeningNative(String path);

    private static native void setPanel(int left, int top, int width, int height, int quarterTurns, boolean on);

    private static native void setCursorImage(int width, int height, byte[] rgba);

    private static native void setCursorPos(
            int x, int y, int w, int h, int panelW, int panelH, boolean visible);

    private static native void setDisplayRefreshRate(int displayId, float modeHz, float liveHz, boolean capped);

    private DisplayLink() {}
}
