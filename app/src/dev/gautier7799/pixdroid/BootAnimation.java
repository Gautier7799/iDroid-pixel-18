// SPDX-License-Identifier: GPL-3.0-or-later

package dev.gautier7799.pixdroid;

import android.graphics.Canvas;
import android.graphics.Paint;

/**
 * What the panel shows while iOS is not there yet: four pixels fall into place, and the
 * last one lights. It is Pixdroid's own mark, the same one its launcher icon draws.
 *
 * The picture is a function of the time alone and is drawn in its own units: the grid is
 * PIXEL wide with its gaps, its middle at x = 0, y growing downwards.
 */
final class BootAnimation {
    /** Seconds after which the story has been told; from then on the picture only idles. */
    static final float INTRO = 2.6f;
    /** The mark's width and how far it reaches above and below the origin. */
    static final float WIDTH = 232, TOP = -150, BOTTOM = 74;

    private static final int WHITE = 0xFFF5F5F7, GREEN = 0xFF3DDC84;

    /** A pixel's side, the gap between two, and their corners, in units. */
    private static final float PIXEL = 62, GAP = 16, CORNER = 14;
    /** A pixel's fall, and the delay between two of them. */
    private static final float FALL = 0.34f, STEP = 0.14f;
    /** Where the grid's middle sits: the box the panel centres is TOP..BOTTOM. */
    private static final float MIDDLE = -38;
    /** While it waits, the lit pixel breathes. */
    private static final float BREATH = 2.8f;

    private final Paint fill = new Paint(Paint.ANTI_ALIAS_FLAG);

    /** Draws the picture at `t` seconds, its origin at (cx, cy), `unit` pixels to a unit. */
    void draw(Canvas c, float cx, float cy, float unit, float t) {
        c.save();
        c.translate(cx, cy);
        c.scale(unit, unit);
        float side = PIXEL + GAP, left = -side / 2, top = MIDDLE - side / 2;
        for (int i = 0; i < 4; i++) {
            float in = cubicOut(seg(t, i * STEP, i * STEP + FALL));
            if (in <= 0) continue;
            float x = left + (i % 2) * side, y = top + (i / 2) * side - (1 - in) * 90;
            fill.setColor(i == 3 ? GREEN : WHITE);
            float alpha = in;
            if (t > INTRO) alpha *= 0.8f + 0.2f * cos(TAU * (t - INTRO) / BREATH);  // the lit one glows and dims a little
            fill.setAlpha((int) (255 * Math.max(0, Math.min(1, alpha))));
            c.drawRoundRect(x, y, x + PIXEL, y + PIXEL, CORNER, CORNER, fill);
        }
        c.restore();
    }

    // ---- arithmetic ----

    private static final float TAU = (float) (2 * Math.PI);

    private static float cos(float a) {
        return (float) Math.cos(a);
    }

    /** How far `t` is through [from, to], from 0 to 1. */
    private static float seg(float t, float from, float to) {
        return Math.max(0, Math.min(1, (t - from) / (to - from)));
    }

    private static float cubicOut(float u) {
        return 1 - (1 - u) * (1 - u) * (1 - u);
    }
}
