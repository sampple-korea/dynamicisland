package dev.android.dynamicisland.island.graphics;

import android.graphics.Canvas;
import android.graphics.ColorFilter;
import android.graphics.Paint;
import android.graphics.PixelFormat;
import android.graphics.drawable.Drawable;

/**
 * A round-tipped starburst drawn in code, the island's own mark for Claude: it does not depend on the installed app's
 * icon, which a user may have replaced. It keeps its own colour.
 */
public final class StarburstIcon extends Drawable {
    private static final int RAYS = 12;
    /** Ray lengths cycle through these fractions of the radius, so the burst looks hand-cut, not mechanical. */
    private static final float[] LENGTHS = {1f, .8f, .95f, .75f};
    private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);

    public StarburstIcon(int colour) {
        paint.setColor(colour);
        paint.setStyle(Paint.Style.STROKE);
        paint.setStrokeCap(Paint.Cap.ROUND);
    }

    @Override public void draw(Canvas canvas) {
        float cx = getBounds().exactCenterX();
        float cy = getBounds().exactCenterY();
        float radius = Math.min(getBounds().width(), getBounds().height()) / 2f * .92f;
        paint.setStrokeWidth(radius * .17f);
        for (int i = 0; i < RAYS; i++) {
            double angle = Math.PI * 2 * i / RAYS;
            float length = radius * LENGTHS[i % LENGTHS.length];
            float inner = radius * .16f;
            canvas.drawLine(cx + (float) Math.cos(angle) * inner, cy + (float) Math.sin(angle) * inner,
                    cx + (float) Math.cos(angle) * length, cy + (float) Math.sin(angle) * length, paint);
        }
    }

    @Override public void setAlpha(int alpha) { paint.setAlpha(alpha); }
    @Override public void setColorFilter(ColorFilter filter) { /* keeps its own colour */ }
    @Override public int getOpacity() { return PixelFormat.TRANSLUCENT; }
    @Override public int getIntrinsicWidth() { return 96; }
    @Override public int getIntrinsicHeight() { return 96; }
}
