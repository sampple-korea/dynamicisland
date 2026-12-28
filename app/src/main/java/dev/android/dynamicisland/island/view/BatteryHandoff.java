package dev.android.dynamicisland.island.view;

import android.graphics.Canvas;
import android.graphics.RectF;
import android.graphics.drawable.Drawable;
import dev.android.dynamicisland.island.graphics.Easing;
import dev.android.dynamicisland.island.view.card.HeadphoneBody;

/** Draws one set of battery rings over the pill and card surfaces during their handoff. */
final class BatteryHandoff {
    record Ring(float x, float y, float diameter, float alpha, Drawable icon) {}

    final ContentHandoff handoff;
    private final Ring[] origin;
    private final float centerX, centerY;

    private BatteryHandoff(Card card, RectF bounds) {
        handoff = card.handoff;
        origin = new Ring[card.item.headphones.batteries().size()];
        centerX = bounds.centerX();
        centerY = bounds.centerY();
    }

    static BatteryHandoff capture(Card card, Content content, RectF bounds, float scale, long now) {
        if (!(card.body instanceof HeadphoneBody) || bounds.isEmpty() || card.handoff == null) return null;
        BatteryHandoff flight = new BatteryHandoff(card, bounds);
        if (content instanceof CompactContent compact && compact.captureBatteryRings(bounds, flight.origin, now)) {
            flight.scaleOrigins(scale);
            return flight;
        }
        if (content instanceof BubbleContent bubble && bubble.captureBatteryRing(bounds, flight.origin)) return flight;
        return null;
    }

    private void scaleOrigins(float scale) {
        for (int i = 0; i < origin.length; i++) {
            Ring ring = origin[i];
            if (ring == null) continue;
            origin[i] = new Ring(Easing.lerp(centerX, ring.x(), scale), Easing.lerp(centerY, ring.y(), scale),
                    ring.diameter() * scale, ring.alpha(), ring.icon());
        }
    }

    static boolean active(Card card, long now) {
        return card.batteryHandoff != null && card.handoff != null && !card.handoff.finished(now)
                && card.body instanceof HeadphoneBody;
    }

    void draw(Canvas canvas, Card card, RectF bounds, long now) {
        HeadphoneBody body = (HeadphoneBody) card.body;
        float t = card.handoff.expanded(now);
        float sx = bounds.width() / body.w;
        float sy = bounds.height() / body.h;
        float scale = Math.min(sx, sy);
        float left = card.iMode ? bounds.centerX() - body.w * scale / 2 : bounds.left;
        float top = card.iMode ? bounds.centerY() - body.h * scale / 2 : bounds.top;
        if (card.iMode) sx = sy = scale;
        float opacity = card.iMode ? IslandView.clamp01(card.iModeOpacity.value()) : 1;
        for (int i = 0; i < body.item.headphones.batteries().size(); i++) {
            Ring from = i < origin.length ? origin[i] : null;
            float targetX = left + sx * body.batteryRingX(i);
            float targetY = top + sy * body.batteryRingY(i);
            float targetDiameter = scale * body.batteryRingDiameter();
            float alpha = opacity * Easing.lerp(from == null ? 0 : from.alpha(), 1, t);
            if (alpha <= .001f) continue;
            body.drawFlyingBattery(canvas, i,
                    Easing.lerp(from == null ? centerX : from.x(), targetX, t),
                    Easing.lerp(from == null ? centerY : from.y(), targetY, t),
                    Easing.lerp(from == null ? 0 : from.diameter(), targetDiameter, t),
                    from == null ? null : from.icon(), t, alpha, now);
        }
    }
}
