package dev.android.dynamicisland.island.graphics;

import android.graphics.Canvas;
import android.graphics.ColorFilter;
import android.graphics.PixelFormat;
import android.graphics.drawable.Drawable;
import android.os.SystemClock;

/**
 * Draws another drawable in one colour (none: its own) and ignores the colour filters the island applies to its icons.
 * While {@link #pulsing} it swells and shrinks, so a card that is busy looks busy.
 */
public final class FixedColourIcon extends Drawable {
    private static final long PULSE_MS = 1200L;
    private final Drawable inner;
    private boolean pulsing;

    public FixedColourIcon(Drawable inner, Integer colour) {
        this.inner = inner.mutate();
        if (colour != null) this.inner.setTint(colour);
    }

    public FixedColourIcon pulsing(boolean on) {
        pulsing = on;
        return this;
    }

    /** True while it needs to be drawn again every frame. */
    public boolean animating() {
        return pulsing;
    }

    @Override public void draw(Canvas canvas) {
        inner.setBounds(getBounds());
        if (!pulsing) {
            inner.draw(canvas);
            return;
        }
        float phase = (float) (.5 + .5 * Math.sin(SystemClock.uptimeMillis() % PULSE_MS * Math.PI * 2 / PULSE_MS));
        float scale = .72f + .28f * phase;
        int save = canvas.save();
        canvas.scale(scale, scale, getBounds().exactCenterX(), getBounds().exactCenterY());
        inner.draw(canvas);
        canvas.restoreToCount(save);
        invalidateSelf();
    }

    @Override public void setAlpha(int alpha) { inner.setAlpha(alpha); }
    @Override public void setColorFilter(ColorFilter filter) { /* keeps its own colour */ }
    @Override public int getOpacity() { return PixelFormat.TRANSLUCENT; }
    @Override public int getIntrinsicWidth() { return inner.getIntrinsicWidth(); }
    @Override public int getIntrinsicHeight() { return inner.getIntrinsicHeight(); }
}
