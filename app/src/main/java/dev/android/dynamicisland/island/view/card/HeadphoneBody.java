package dev.android.dynamicisland.island.view.card;

import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.drawable.Drawable;
import android.text.StaticLayout;
import dev.android.dynamicisland.island.graphics.Colors;
import dev.android.dynamicisland.island.graphics.Easing;
import dev.android.dynamicisland.island.model.HeadphoneCard;
import dev.android.dynamicisland.island.model.IslandItem;
import dev.android.dynamicisland.island.view.BatteryMotion;
import dev.android.dynamicisland.island.view.IslandView;
import java.text.NumberFormat;

/** Expanded headphone card with battery rings and an optional animated listening-mode selector. */
public final class HeadphoneBody extends CardBody {
    private static final float ROW_SLIDE_DP = 8;
    public static final long ENTRANCE_MS = ROW_FADE_MS + 2 * IslandView.ROW_STAGGER_MS;
    private static final float PAD = 16.7f;
    private static final float HEIGHT = 118.0f;
    private static final float TITLE_TOP = 17.3f;
    private static final float RING = 37.33f;
    private static final float RING_TOP = 48.97f;
    private static final float RING_PITCH = 54.0f;
    private static final float RING_ICON = 20.0f;
    private static final float BATTERY_ROW_PITCH = 60.0f;
    private static final float LABEL_CENTER = 94.8f;
    private static final float RAIL_TOP = 17.3f;
    private static final float RAIL_W = 28.0f;
    private static final float MODE_PITCH = 28.15f;
    private static final float MODE_ICON = 20.0f;
    /** Extra touch area left of the mode rail and at its ends; on the right it reaches the card edge. */
    private static final float RAIL_SLOP_X = 12.0f, RAIL_SLOP_Y = 6.0f;
    /** The message beside the last ring grows upwards from the battery labels, next to the ring. */
    private static final int DETAIL_LINES = 3;
    private static final float INACTIVE_ALPHA = 0.45f;
    private static final int RAIL_FILL = 0xFF3A3A3B;
    private static final int ICON_ON_WHITE = 0xFF111112;
    private static final long SELECTOR_MS = 260;

    private record SelectionMotion(float fromRow, float fromAlpha, long start) {
        float progress(long now) {
            return Easing.easeInOut((now - start) / (float) SELECTOR_MS);
        }
    }

    private final HeadphoneCard headphones;
    private final StaticLayout title;
    private final String[] labels;
    private final BatteryMotion[] batteries;
    private final Btn[] modeButtons;
    private final StaticLayout detail;
    private final float railX, railHeight, detailRight, detailCenter;
    private final int columns;
    private final int active;
    private final SelectionMotion selection;
    private final Path selectorClip = new Path();

    public HeadphoneBody(IslandView owner, IslandItem item, float w, HeadphoneBody previous) {
        super(owner, item, w);
        headphones = item.headphones;
        int modeCount = headphones.modes().size();
        int batteryCount = headphones.batteries().size();
        railX = w - owner.dp(PAD + RAIL_W);
        railHeight = modeCount == 0 ? 0 : owner.dp(RAIL_W + MODE_PITCH * (modeCount - 1));
        float titleRight = modeCount == 0 ? w - owner.dp(PAD) : railX - owner.dp(8);
        columns = Math.max(1, Math.min(3, 1 + (int) ((titleRight - owner.dp(PAD + RING)) / owner.dp(RING_PITCH))));
        title = IslandView.layout(item.title == null ? "" : item.title, owner.titlePaint,
                Math.max(1, Math.round(titleRight - owner.dp(PAD))), 1);
        NumberFormat percent = NumberFormat.getPercentInstance(
                owner.getContext().getResources().getConfiguration().getLocales().get(0));
        labels = new String[batteryCount];
        for (int i = 0; i < labels.length; i++) {
            int level = headphones.battery(i).level();
            labels[i] = level >= 0 ? percent.format(level / 100.0) : "—";
        }

        long now = IslandView.now();
        batteries = BatteryMotion.update(headphones, previous == null ? null : previous.batteries, now);
        active = headphones.selectedMode();
        selection = selectionFrom(previous, now);
        int last = Math.max(0, batteryCount - 1);
        float lastRow = last / columns * BATTERY_ROW_PITCH;
        detailRight = modeCount == 0 ? titleRight : railX - owner.dp(10);
        detailCenter = owner.dp(batteryCount == 0 ? RING_TOP : LABEL_CENTER + lastRow);
        float detailLeft = batteryCount == 0 ? owner.dp(PAD) : labelRight(last);
        detail = item.detail == null ? null : IslandView.layout(item.detail, owner.smallPaint,
                Math.max(1, Math.round(detailRight - detailLeft)), batteryCount == 0 ? 1 : DETAIL_LINES);
        float batteryHeight = batteryCount == 0 ? RING_TOP + 18 : HEIGHT + lastRow;
        h = Math.max(owner.dp(batteryHeight), owner.dp(RAIL_TOP * 2) + railHeight);

        modeButtons = new Btn[modeCount];
        for (int i = 0; i < modeCount; i++) {
            Runnable action = headphones.modes().get(i).action();
            if (action == null) continue;
            Btn button = new Btn();
            float cy = modeStop(i);
            float radius = owner.dp(RAIL_W / 2);
            button.r.set(railX, cy - radius, railX + owner.dp(RAIL_W), cy + radius);
            button.circle = true;
            button.bg = Colors.TRANSPARENT_MARK;
            button.run = action;
            buttons.add(button);
            modeButtons[i] = button;
        }
    }

    /** The discs touch each other, so a tap beside one belongs to the nearest, not to the first within reach. */
    @Override
    public Btn hit(float lx, float ly) {
        if (modeButtons.length == 0) return super.hit(lx, ly);
        float top = owner.dp(RAIL_TOP), slop = owner.dp(RAIL_SLOP_Y);
        if (lx < railX - owner.dp(RAIL_SLOP_X) || lx > w || ly < top - slop || ly > top + railHeight + slop) return null;
        int row = Math.round((ly - modeStop(0)) / owner.dp(MODE_PITCH));
        return modeButtons[Math.max(0, Math.min(modeButtons.length - 1, row))];
    }

    private SelectionMotion selectionFrom(HeadphoneBody previous, long now) {
        if (previous == null || previous.headphones.modes().size() != headphones.modes().size()) return null;
        if (previous.active == active) return previous.selection;
        float alpha = previous.selectionAlpha(now);
        float row = alpha > 0 ? previous.selectionRow(now) : active;
        return new SelectionMotion(row, alpha, now);
    }

    private float selectionRow(long now) {
        if (selection == null) return active;
        return Easing.lerp(selection.fromRow(), active >= 0 ? active : selection.fromRow(), selection.progress(now));
    }

    private float selectionAlpha(long now) {
        float target = active < 0 ? 0 : 1;
        return selection == null ? target : Easing.lerp(selection.fromAlpha(), target, selection.progress(now));
    }

    @Override
    public boolean animating(long now) {
        return selection != null && now - selection.start() < SELECTOR_MS || BatteryMotion.animating(batteries, now);
    }

    /** Centre of icon and disc {@code i} in the rail: the ends are inset by half the disc. */
    private float modeStop(float i) {
        return owner.dp(RAIL_TOP + RAIL_W / 2 + MODE_PITCH * i);
    }

    private float ringLeft(int i) {
        return owner.dp(PAD + (i % columns) * RING_PITCH);
    }

    private float labelRight(int i) {
        return ringLeft(i) + owner.dp(RING / 2.0f) + owner.dp(28.0f);
    }

    public float batteryRingX(int index) {
        return ringLeft(index) + owner.dp(RING / 2);
    }

    public float batteryRingY(int index) {
        return owner.dp(RING_TOP + RING / 2 + (index / columns) * BATTERY_ROW_PITCH);
    }

    public float batteryRingDiameter() {
        return owner.dp(RING);
    }

    /** Screen-space ring used while the compact ring travels to its expanded slot. */
    public void drawFlyingBattery(Canvas canvas, int index, float cx, float cy, float diameter,
                                  Drawable sourceIcon, float progress, float alpha, long now) {
        var battery = headphones.battery(index);
        BatteryMotion motion = batteries[index];
        float freshness = motion.freshness(now);
        owner.drawHeadphoneBatteryGauge(canvas, cx, cy, diameter, motion.level(now), freshness, alpha);
        int tint = Colors.blend(IslandView.HEADPHONE_STALE_COLOR, Colors.WHITE, freshness);
        float size = diameter * Easing.lerp(IslandView.BUDS_ICON_RATIO, RING_ICON / RING, progress);
        Drawable target = battery.icon();
        if (sourceIcon != null && sourceIcon != target && progress < 1) {
            owner.drawDrawable(canvas, sourceIcon, false, tint, cx - size / 2, cy - size / 2,
                    size, alpha * (1 - progress), 0);
        }
        if (target != null && (sourceIcon == target || progress > 0)) {
            float iconX = cx - size / 2 + battery.iconOffset() * size * progress;
            float iconAlpha = sourceIcon == null || sourceIcon == target ? alpha : alpha * progress;
            owner.drawDrawable(canvas, target, false, tint, iconX, cy - size / 2, size, iconAlpha, 0);
        }
    }

    @Override
    public void draw(Canvas c, float x, float y, float alpha, long elapsed) {
        drawWithBatteryRings(c, x, y, alpha, elapsed, true);
    }

    public void drawWithBatteryRings(Canvas c, float x, float y, float alpha, long elapsed, boolean rings) {
        float titleProgress = rowAlpha(elapsed, 0);
        float titleAlpha = alpha * titleProgress;
        owner.titlePaint.setColor(Colors.withAlpha(Colors.WHITE, titleAlpha));
        IslandView.drawLayout(c, title, x + owner.dp(PAD),
                y + owner.dp(TITLE_TOP + (1 - titleProgress) * ROW_SLIDE_DP));

        float batteryProgress = rowAlpha(elapsed, 1);
        float a = alpha * batteryProgress;
        float batteryY = y + owner.dp((1 - batteryProgress) * ROW_SLIDE_DP);
        if (detail != null) {
            owner.smallPaint.setColor(Colors.withAlpha(Colors.TEXT_SECONDARY, a));
            float dx = x + detailRight - detail.getWidth();
            IslandView.drawLayout(c, detail, dx, batteryY + detailCenter + detail.getLineBottom(0) / 2f - detail.getHeight());
        }

        long now = IslandView.now();
        for (int i = 0; i < labels.length; i++) {
            float cx = x + batteryRingX(i);
            float rowOffset = owner.dp((i / columns) * BATTERY_ROW_PITCH);
            if (rings) {
                drawFlyingBattery(c, i, cx, batteryY + batteryRingY(i), batteryRingDiameter(),
                        null, 1, a, now);
            }
            int tint = Colors.blend(IslandView.HEADPHONE_STALE_COLOR, Colors.WHITE, batteries[i].freshness(now));
            Paint.FontMetrics fm = owner.trailPaint.getFontMetrics();
            owner.trailPaint.setColor(Colors.withAlpha(tint, a));
            c.drawText(labels[i], cx - (owner.trailPaint.measureText(labels[i]) / 2.0f),
                    batteryY + owner.dp(LABEL_CENTER) + rowOffset - ((fm.ascent + fm.descent) / 2.0f), owner.trailPaint);
        }

        float controlsProgress = rowAlpha(elapsed, 2);
        float controlsY = y + owner.dp((1 - controlsProgress) * ROW_SLIDE_DP);
        float controlsAlpha = alpha * controlsProgress;
        if (railHeight > 0) drawSelector(c, x, controlsY, controlsAlpha);
        drawButtons(c, x, controlsY, controlsAlpha);
    }

    private void drawSelector(Canvas c, float x, float y, float a) {
        owner.fillPaint.setColor(Colors.withAlpha(RAIL_FILL, a));
        c.drawRoundRect(x + railX, y + owner.dp(RAIL_TOP), x + railX + owner.dp(RAIL_W),
                y + owner.dp(RAIL_TOP) + railHeight, owner.dp(RAIL_W / 2.0f), owner.dp(RAIL_W / 2.0f),
                owner.fillPaint);
        float modeCx = x + railX + (owner.dp(RAIL_W) / 2.0f);
        drawModes(c, modeCx, y, Colors.WHITE, a * INACTIVE_ALPHA, 0, Float.POSITIVE_INFINITY);

        long now = IslandView.now();
        float selectorAlpha = a * selectionAlpha(now);
        if (selectorAlpha > .001f) {
            float selectorY = y + modeStop(selectionRow(now));
            float radius = owner.dp(RAIL_W / 2);
            owner.fillPaint.setColor(Colors.withAlpha(Colors.WHITE, selectorAlpha));
            c.drawCircle(modeCx, selectorY, radius, owner.fillPaint);

            // The icons are fixed. Their dark tint is revealed wherever the white disc passes over them.
            selectorClip.rewind();
            selectorClip.addCircle(modeCx, selectorY, radius, Path.Direction.CW);
            int save = c.save();
            c.clipPath(selectorClip);
            drawModes(c, modeCx, y, ICON_ON_WHITE, selectorAlpha, selectorY, radius);
            c.restoreToCount(save);
        }
    }

    private void drawModes(Canvas canvas, float cx, float y, int color, float alpha, float discY, float radius) {
        float slot = owner.dp(MODE_ICON);
        for (int i = 0; i < headphones.modes().size(); i++) {
            Drawable icon = headphones.modes().get(i).icon();
            if (icon == null) continue;
            float cy = y + modeStop(i);
            if (Math.abs(cy - discY) >= radius + slot / 2) continue;
            float size = slot * buttonIconScale(modeButtons[i]);
            owner.drawDrawable(canvas, icon, false, color, cx - size / 2, cy - size / 2, size, alpha, 0);
        }
    }
}
