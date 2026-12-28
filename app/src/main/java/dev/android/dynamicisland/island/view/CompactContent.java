package dev.android.dynamicisland.island.view;

import static dev.android.dynamicisland.island.view.IslandView.BUDS_RING_DP;

import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.RectF;
import android.text.TextUtils;
import dev.android.dynamicisland.island.graphics.Colors;
import dev.android.dynamicisland.island.graphics.Easing;
import dev.android.dynamicisland.island.model.HeadphoneCard;
import dev.android.dynamicisland.island.model.IslandItem;
import java.util.regex.Matcher;

/**
 * Content of the compact pill: a leading icon at the left and, when the item has one, trailing text,
 * chronometer or indicator at the right. With a camera hole the two sides are placed left and right of
 * the hole. For sports items ({@code teams}) the leading icon is the home team's logo and the trailing
 * side is the away team's logo, with the score in between (or, around a hole, one score on each side).
 */
public final class CompactContent extends Content {
    /** Smallest width the trailing part may be squeezed to. */
    private static final float MIN_TRAILING_DP = 20.0f;
    private static final float BUDS_EDGE_DP = 3.0f;
    private static final float BUDS_GAP_DP = 7.0f;
    private static final long BUDS_MORPH_MS = 340;
    private static final int BUDS_INTRO = 0, BUDS_PAIR = 1, BUDS_LEFT = 2, BUDS_RIGHT = 3;
    private final int budsLayout;
    private final BudsMorph budsMorph;
    private final BatteryMotion[] batteries;

    private record BudsMorph(float[] from, long start) {
        float progress(long now) {
            return Easing.easeInOut((now - start) / (float) BUDS_MORPH_MS);
        }
    }
    /** Home score, shown beside the home logo (only when the score text splits around a hole). */
    String scoreA;
    /** Away score, shown beside the away logo. */
    String scoreB;
    float scoreW;
    final boolean teams;
    String trailText;
    float trailW;
    String leadingLabel;
    float leadingLabelW;
    private final dev.android.dynamicisland.island.graphics.BatteryBar bar = new dev.android.dynamicisland.island.graphics.BatteryBar();
    private final Paint.FontMetrics metrics = new Paint.FontMetrics();

    CompactContent(IslandView owner, IslandItem item) {
        this(owner, item, null);
    }

    CompactContent(IslandView owner, IslandItem item, Content previous) {
        super(owner, item);
        // turned at a camera on the side, the logos and the score would lie on their sides: icons only there
        teams = item.hasTeams() && owner.contentTurn() == 0;
        budsLayout = budsLayout(item);
        CompactContent prior = previous instanceof CompactContent compact && item.key.equals(compact.item.key)
                ? compact : null;
        long now = IslandView.now();
        budsMorph = prior == null ? null : morphFrom(prior, now);
        batteries = BatteryMotion.update(budsLayout < 0 ? null : item.headphones,
                prior == null ? null : prior.batteries, now);
        remeasure();
    }

    private static int budsLayout(IslandItem item) {
        if (item.eventLayout != IslandItem.EventLayout.BUDS) return -1;
        if (item.budsIntro) return BUDS_INTRO;
        return switch (item.budsSingleSide()) {
            case 0 -> BUDS_LEFT;
            case 1 -> BUDS_RIGHT;
            default -> BUDS_PAIR;
        };
    }

    private BudsMorph morphFrom(CompactContent previous, long now) {
        if (budsLayout < 0 || previous.budsLayout < 0) return null;
        if (previous.budsLayout == budsLayout) return previous.budsMorph;

        // A reconnect can reverse the movement while the previous change is still visible.
        float progress = previous.budsProgress(now);
        float[] from = new float[4];
        for (int i = 0; i < from.length; i++) from[i] = previous.budsWeight(i, progress);
        return new BudsMorph(from, now);
    }

    boolean budsAnimating(long now) {
        return budsMorph != null && now - budsMorph.start() < BUDS_MORPH_MS;
    }

    @Override
    boolean animating(long now) {
        return budsAnimating(now) || BatteryMotion.animating(batteries, now);
    }

    private float budsProgress(long now) {
        return budsMorph == null ? 1 : budsMorph.progress(now);
    }

    private float budsWeight(int layout, float progress) {
        float target = layout == budsLayout ? 1 : 0;
        return budsMorph == null ? target : Easing.lerp(budsMorph.from()[layout], target, progress);
    }

    /** Recomputes the trailing text and width after the item changed; returns whether the width changed. */
    boolean remeasure() {
        if (item.eventLayout == IslandItem.EventLayout.BUDS) {
            float room = (budsWidth(BUDS_INTRO) - holeSpace()) / 2 - owner.dp(BUDS_EDGE_DP + BUDS_GAP_DP);
            trailText = item.title == null ? null
                    : TextUtils.ellipsize(item.title, owner.trailPaint, Math.max(0, room), TextUtils.TruncateAt.END).toString();
            return false;
        }
        float width;
        String text = owner.trailingString(item);
        if (item.eventLayout == IslandItem.EventLayout.BATTERY && item.batteryPercent >= 0) {
            text = java.text.NumberFormat.getPercentInstance(owner.getResources().getConfiguration().getLocales().get(0))
                    .format(item.batteryPercent / 100d);
        }
        if (teams && !IslandItem.hasContent(text)) {
            text = null; // a match that has not started: the logos alone, no lone dash between them
        }
        leadingLabel = null;
        leadingLabelW = 0;
        if (!turned() && item.compactLabel != null && item.trailing == IslandItem.Trailing.TEXT
                && !item.compactLabel.toString().equals(text)) {
            float lead = wideBattery() ? 0 : owner.leadSize + owner.innerGap;
            float room = holeSpace() > 0 ? (widthCap() - holeSpace()) / 2 - owner.holeGap - owner.padding
                    - Math.min(owner.holeTextPadding, owner.dp(16)) - lead
                    : widthCap() - owner.padding * 2 - lead - owner.innerGap
                    - Math.max(owner.dp(MIN_TRAILING_DP), text == null ? 0 : owner.trailPaint.measureText(text));
            if (room >= owner.dp(16)) {
                leadingLabel = TextUtils.ellipsize(item.compactLabel, owner.trailPaint,
                        Math.min(owner.dp(96), room), TextUtils.TruncateAt.END).toString();
                leadingLabelW = owner.trailPaint.measureText(leadingLabel);
            }
        }
        float maxTrail = maxTrailingWidth();
        if (teams && holeSpace() > 0.0f && splitScore(text)) {
            float maxHalf = Math.max(0.0f, (maxTrail - owner.leadSize) - owner.innerGap);
            scoreA = TextUtils.ellipsize(scoreA, owner.trailPaint, maxHalf, TextUtils.TruncateAt.END).toString();
            scoreB = TextUtils.ellipsize(scoreB, owner.trailPaint, maxHalf, TextUtils.TruncateAt.END).toString();
            scoreW = Math.max(owner.trailPaint.measureText(scoreA), owner.trailPaint.measureText(scoreB));
            width = owner.leadSize + owner.innerGap + scoreW;
        } else if (teams) {
            scoreA = null;
            scoreB = null;
            float maxScore = Math.max(0.0f, (maxTrail - owner.leadSize) - owner.innerGap);
            if (text != null && item.trailing == IslandItem.Trailing.TEXT) {
                text = TextUtils.ellipsize(text, owner.trailPaint, maxScore, TextUtils.TruncateAt.END).toString();
            } else {
                text = null;
            }
            scoreW = text == null ? 0.0f : owner.trailPaint.measureText(text);
            width = owner.leadSize + scoreW + (text != null ? owner.innerGap : 0.0f);
        } else {
            if (text != null && item.trailing == IslandItem.Trailing.TEXT) {
                text = TextUtils.ellipsize(text, owner.trailPaint, maxTrail, TextUtils.TruncateAt.END).toString();
            }
            width = Math.min(owner.trailingWidth(item, text), maxTrail);
            if (turned() && width > 0.0f) {
                // upright across the turned pill: as long along it as an icon, shrunk to fit across it; text that would
                // be too small to read is left out
                float natural = owner.trailingWidth(item, text);
                float scale = Math.min(1.0f, owner.turnedRoom() / natural);
                boolean words = item.trailing == IslandItem.Trailing.TEXT || item.trailing == IslandItem.Trailing.CHRONOMETER;
                if (words && scale < IconPainter.MIN_TURNED_TEXT_SCALE) {
                    text = null;
                    width = 0.0f;
                } else {
                    width = owner.leadSize;
                }
            }
            if (wideBattery()) {
                // the percentage stays beside a battery glyph on the far right
                width += barW() + (text != null ? owner.innerGap : 0.0f);
            }
        }
        boolean changed = Math.abs(width - trailW) > 0.5f;
        trailText = text;
        trailW = width;
        return changed;
    }

    /** Splits a "2 - 1" style score into {@link #scoreA} and {@link #scoreB}; false if it does not match. */
    private boolean splitScore(String text) {
        scoreA = null;
        scoreB = null;
        if (text == null || item.trailing != IslandItem.Trailing.TEXT) {
            return false;
        }
        Matcher m = IslandView.SCORE.matcher(text.trim());
        if (!m.matches()) {
            return false;
        }
        scoreA = m.group(1);
        scoreB = m.group(2);
        return true;
    }

    /** The widest this pill may be: the status bar's width for a full-width popup, else the user's widest pill. */
    private float widthCap() {
        return fullWidth() ? owner.fullPillW : owner.maxPillW;
    }

    /** Reserve both sides of a shifted cutout in the symmetric width calculation. */
    private float holeSpace() {
        if (owner.holeD <= 0 || owner.holeOffsetX == 0) return owner.holeD;
        float space = owner.holeD + 2 * Math.abs(owner.holeOffsetX);
        float side = owner.holeGap + owner.padding + owner.leadSize;
        return space + 2 * side <= widthCap() ? space : 0;
    }

    private float maxTrailingWidth() {
        float minWidth = owner.dp(MIN_TRAILING_DP);
        if (holeSpace() > 0.0f) {
            return Math.max(minWidth, (((widthCap() - holeSpace()) / 2.0f) - owner.holeGap) - owner.padding - holeClearance());
        }
        return Math.max(minWidth, ((widthCap() - (owner.padding * 2.0f)) - leadingWidth()) - owner.innerGap);
    }

    private float holeClearance() {
        float spare = (widthCap() - holeSpace()) / 2f - owner.holeGap - owner.padding
                - Math.max(leadingWidth(), owner.dp(MIN_TRAILING_DP));
        return Math.max(0, Math.min(owner.holeTextPadding, spare));
    }

    @Override
    float desiredWidth() {
        if (budsLayout >= 0) return budsWidth(budsLayout);
        float width;
        if (holeSpace() > 0.0f) {
            // both sides get the width of the wider one, so the pill stays symmetric around the hole
            float side = Math.max(leadingWidth(), trailW);
            float extra = trailW > 0 ? holeClearance() : 0;
            width = holeSpace() + ((owner.holeGap + extra + side + owner.padding) * 2.0f);
        } else {
            width = (trailW > 0.0f ? owner.innerGap + trailW : 0.0f) + (owner.padding * 2.0f) + leadingWidth();
        }
        if (fullWidth()) {
            width = widthCap();
        }
        return Math.max(owner.minPillW, Math.min(width, widthCap()));
    }

    /** The wide charging pill: the word on the left, the percentage and a battery glyph on the right, no gauge. */
    private boolean wideBattery() {
        return fullWidth() && item.eventLayout == IslandItem.EventLayout.BATTERY && item.batteryPercent >= 0;
    }

    /** The island is drawn turned at a camera on the side: icons stand upright, there is no room for words beside them. */
    private boolean turned() {
        return owner.contentTurn() != 0;
    }

    /** A full-width popup, except on a turned island, where it would run along the side of the screen. */
    private boolean fullWidth() {
        return item.fullWidth && !turned();
    }

    private float barH() {
        return owner.leadSize * 0.78f;
    }

    private float barW() {
        return barH() * dev.android.dynamicisland.island.graphics.BatteryBar.ASPECT;
    }

    private float leadingWidth() {
        if (wideBattery()) return leadingLabelW;
        if (!owner.hasRecordingWaveform(item) || turned()) return owner.leadSize + (leadingLabel == null ? 0 : owner.innerGap + leadingLabelW);
        float available = holeSpace() > 0 ? (widthCap() - holeSpace()) / 2f - owner.holeGap - owner.padding
                : widthCap() - owner.padding * 2f - owner.innerGap - owner.dp(MIN_TRAILING_DP);
        return Math.max(owner.leadSize, Math.min(owner.dp(42), available));
    }

    private float budsWidth(int layout) {
        float side = owner.dp(BUDS_RING_DP);
        if (layout == BUDS_INTRO) {
            side = owner.dp(BUDS_RING_DP * 3 + BUDS_EDGE_DP * 2);
        } else if (layout != BUDS_PAIR) {
            side = Math.max(side, owner.playerWaveformWidth());
        }
        float width = holeSpace() + 2 * (side + owner.dp(BUDS_EDGE_DP + BUDS_GAP_DP));
        return Math.max(owner.minPillW, Math.min(width, widthCap()));
    }

    boolean captureBatteryRings(RectF shape, BatteryHandoff.Ring[] rings, long now) {
        if (budsLayout < 0) return false;
        drawBuds(null, shape, 1, now, rings, true);
        for (BatteryHandoff.Ring ring : rings) {
            if (ring != null) return true;
        }
        return false;
    }

    void drawWithoutBatteryRings(Canvas canvas, RectF shape, float alpha, long now) {
        drawBuds(canvas, shape, alpha, now, null, false);
    }

    private void drawBuds(Canvas c, RectF shape, float alpha, long now, BatteryHandoff.Ring[] capture, boolean rings) {
        float progress = budsProgress(now);
        float intro = budsWeight(BUDS_INTRO, progress);
        float pair = budsWeight(BUDS_PAIR, progress);
        float left = budsWeight(BUDS_LEFT, progress);
        float right = budsWeight(BUDS_RIGHT, progress);
        float midY = shape.centerY();
        boolean reserveHole = holeSpace() > 0;
        float axis = shape.centerX() + (reserveHole ? owner.holeOffsetX : 0);
        float divider = (reserveHole ? owner.holeD / 2 : 0) + owner.dp(BUDS_GAP_DP);
        float leftEdge = axis - divider;
        float rightEdge = axis + divider;
        float room = Math.min(leftEdge - shape.left, shape.right - rightEdge) - owner.dp(BUDS_EDGE_DP);
        if (room <= 0) return;

        float gap = Math.min(owner.dp(BUDS_EDGE_DP), room / 5);
        float ring = Math.min(owner.dp(BUDS_RING_DP), room);
        float introRing = Math.min(ring, (room - gap * 2) / 3);
        float firstRing = leftEdge - introRing * 2.5f - gap * 2;
        float secondRing = firstRing + introRing + gap;
        if (rings) {
            drawMovingBud(c, capture, 0, firstRing, leftEdge - ring / 2, midY, introRing, ring, intro, pair + left, alpha);
            drawMovingBud(c, capture, 1, secondRing, rightEdge + ring / 2, midY, introRing, ring, intro, pair + right, alpha);
            if (intro > .001f) placeBud(c, capture, 2, leftEdge - introRing / 2, midY, introRing, alpha * intro);
        }
        if (capture != null) return;
        if (intro > .001f) {
            if (trailText != null) {
                int save = c.save();
                c.clipRect(rightEdge, shape.top, shape.right - owner.dp(BUDS_EDGE_DP), shape.bottom);
                owner.trailPaint.setColor(Colors.withAlpha(Colors.WHITE, alpha * intro));
                owner.trailPaint.getFontMetrics(metrics);
                c.drawText(trailText, rightEdge + owner.dp(8) * (1 - intro),
                        midY - (metrics.ascent + metrics.descent) / 2, owner.trailPaint);
                c.restoreToCount(save);
            }
        }

        if (left > .001f) drawBudsWave(c, shape, rightEdge, shape.right, rightEdge, alpha * left);
        if (right > .001f) drawBudsWave(c, shape, shape.left, leftEdge,
                leftEdge - owner.playerWaveformWidth(), alpha * right);
    }

    private void drawMovingBud(Canvas c, BatteryHandoff.Ring[] capture, int index, float introX, float settledX, float cy,
                               float introSize, float size, float intro, float settled, float alpha) {
        float visibility = intro + settled;
        if (visibility <= .001f) return;
        float position = settled / visibility;
        placeBud(c, capture, index, Easing.lerp(introX, settledX, position), cy,
                Easing.lerp(introSize, size, position), alpha * visibility);
    }

    private void drawBudsWave(Canvas c, RectF shape, float clipLeft, float clipRight, float left, float alpha) {
        int save = c.save();
        c.clipRect(clipLeft, shape.top, clipRight, shape.bottom);
        owner.drawPlayerWaveform(c, left, shape.centerY(), alpha);
        c.restoreToCount(save);
    }

    private void placeBud(Canvas c, BatteryHandoff.Ring[] capture, int index, float cx, float cy,
                          float diameter, float alpha) {
        if (capture == null) {
            drawBudRing(c, index, cx, cy, diameter, alpha);
        } else if (index < capture.length) {
            capture[index] = new BatteryHandoff.Ring(cx, cy, diameter, alpha, item.headphoneBattery(index).icon());
        }
    }

    private void drawBudRing(Canvas c, int index, float cx, float cy, float diameter, float alpha) {
        HeadphoneCard.Battery battery = item.headphoneBattery(index);
        long now = IslandView.now();
        BatteryMotion motion = index < batteries.length ? batteries[index] : null;
        float level = motion == null ? battery.level() : motion.level(now);
        float freshness = motion == null ? (battery.current() ? 1 : 0) : motion.freshness(now);
        owner.drawHeadphoneBatteryGauge(c, cx, cy, diameter, level, freshness, alpha);
        owner.drawBudsIcon(c, battery.icon(), cx, cy, diameter, freshness, alpha);
    }

    @Override
    void draw(Canvas c, RectF shape, float alpha, long elapsedIn) {
        if (budsLayout >= 0) {
            drawBuds(c, shape, alpha, IslandView.now(), null, true);
            return;
        }
        if (item.trailing == IslandItem.Trailing.CHRONOMETER) {
            trailText = owner.trailingString(item);
        }
        float midY = shape.centerY();
        float lead = Math.min(owner.leadSize, shape.height() * 0.8f);
        if (teams) {
            drawTeams(c, shape, midY, lead, alpha);
            return;
        }
        if (owner.hasRecordingWaveform(item) && !turned()) {
            float room = holeSpace() > 0 ? shape.width() / 2f - holeSpace() / 2f - owner.holeGap - owner.padding
                    : shape.width() - owner.padding * 2f - (trailW > 0 ? trailW + owner.innerGap : 0);
            owner.drawRecordingWaveform(c, item, shape.left + owner.padding, midY,
                    Math.max(1f, Math.min(leadingWidth(), room)), lead * .9f, alpha);
        } else {
            if (!wideBattery()) owner.drawLeadingMono(c, item, shape.left + owner.padding, midY, lead, alpha);
            if (leadingLabel != null) {
                float left = shape.left + owner.padding + (wideBattery() ? 0.0f : owner.leadSize + owner.innerGap);
                float limit = holeSpace() > 0 ? shape.centerX() - holeSpace() / 2 - owner.holeGap - holeClearance()
                        : shape.right - owner.padding - trailW - owner.innerGap;
                int save = c.save();
                c.clipRect(left, shape.top, Math.max(left, limit), shape.bottom);
                owner.trailPaint.setColor(Colors.withAlpha(Colors.WHITE, alpha));
                Paint.FontMetrics fm = metrics;
            owner.trailPaint.getFontMetrics(fm);
                c.drawText(leadingLabel, left, midY - (fm.ascent + fm.descent) / 2, owner.trailPaint);
                c.restoreToCount(save);
            }
        }
        if (wideBattery()) {
            float right = shape.right - owner.padding;
            bar.draw(c, right, midY, barH(), item.batteryPercent, item.fillAccent(), alpha);
            if (trailText != null) {
                float textW = Math.max(0.0f, trailW - barW() - owner.innerGap);
                owner.drawTrailing(c, item, trailText, right - barW() - owner.innerGap, midY, textW, alpha);
            }
            return;
        }
        if (trailW > 0.0f) {
            owner.drawTrailing(c, item, trailText, shape.right - owner.padding, midY, trailW, alpha);
        }
    }

    private void drawTeams(Canvas c, RectF shape, float midY, float lead, float alpha) {
        float corner = lead * 0.14f;
        float logoTop = midY - (lead / 2.0f);
        float leftLogoX = shape.left + owner.padding;
        float rightLogoX = (shape.right - owner.padding) - lead;
        owner.drawDrawable(c, item.leftImage, true, 0, leftLogoX, logoTop, lead, alpha, corner);
        owner.drawDrawable(c, item.rightImage, true, 0, rightLogoX, logoTop, lead, alpha, corner);
        if (scoreA != null) {
            // split score: each half sits next to its team's logo, on either side of the hole
            owner.trailPaint.setColor(Colors.withAlpha(Colors.WHITE, alpha));
            Paint.FontMetrics fm = metrics;
            owner.trailPaint.getFontMetrics(fm);
            float baseline = midY - ((fm.ascent + fm.descent) / 2.0f);
            owner.scores().drawSide(c, item, ScoreRolls.PILL, true, scoreA, owner.trailPaint, leftLogoX + lead + owner.innerGap, baseline);
            owner.scores().drawSide(c, item, ScoreRolls.PILL, false, scoreB, owner.trailPaint,
                    (rightLogoX - owner.innerGap) - owner.trailPaint.measureText(scoreB), baseline);
            return;
        }
        if (trailText != null) {
            owner.trailPaint.setColor(Colors.withAlpha(Colors.WHITE, alpha));
            Paint.FontMetrics fm = metrics;
            owner.trailPaint.getFontMetrics(fm);
            owner.scores().drawWhole(c, item, ScoreRolls.PILL, trailText, owner.trailPaint,
                    (rightLogoX - owner.innerGap) - scoreW, midY - ((fm.ascent + fm.descent) / 2.0f));
        }
    }
}
