package dev.android.dynamicisland.island.view;

import android.graphics.Canvas;
import android.graphics.Paint;
import dev.android.dynamicisland.island.model.IslandItem;
import dev.android.dynamicisland.island.model.SportsScore;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Rolls the digits of a sports score that changed, like the digits of a clock. The change is taken from the item
 * update, not from what was drawn before, so a card that opens because of the goal rolls as well: each surface keeps
 * showing the old score until it can be seen, and rolls then. Main thread only.
 */
final class ScoreRolls {
    /** The places a score is drawn in; each one rolls by itself. */
    static final int PILL = 0, CARD = 1;

    /** Below this opacity a roll would go unseen: it waits. */
    private static final int SEEN_ALPHA = 150;
    /** A surface that was not seen by then shows the new score at once. */
    private static final long WAIT_MS = 1500;
    /** Keeps frames coming while a surface waits, so the old score can never stay. */
    private static final long KEEP_DRAWING_MS = 100;

    private static final class Change {
        final SportsScore from, to;
        final long at;
        /** When each surface began to roll; 0 while it waits. */
        final long[] start = new long[2];

        Change(SportsScore from, SportsScore to, long at) {
            this.from = from;
            this.to = to;
            this.at = at;
        }
    }

    private final IslandView view;
    private final Paint.FontMetrics metrics = new Paint.FontMetrics();
    private final Map<String, Change> changes = new HashMap<>();
    private long busyUntil;

    ScoreRolls(IslandView view) {
        this.view = view;
    }

    /** The item list is about to be replaced: remembers which matches have another score now. */
    void update(List<IslandItem> before, List<IslandItem> after) {
        if (changes.isEmpty() && !hasTeams(after)) return;
        Set<String> live = new HashSet<>();
        for (IslandItem item : after) {
            if (item == null || !item.hasTeams()) continue;
            live.add(item.key);
            SportsScore now = SportsScore.of(item);
            for (IslandItem old : before) {
                if (old == null || !item.key.equals(old.key)) continue;
                SportsScore was = SportsScore.of(old);
                if (was != null && now != null && !was.equals(now)) changes.put(item.key, new Change(was, now, IslandView.now()));
                break;
            }
        }
        changes.keySet().retainAll(live);
    }

    private static boolean hasTeams(List<IslandItem> items) {
        for (IslandItem item : items) if (item != null && item.hasTeams()) return true;
        return false;
    }

    boolean rolling() {
        return IslandView.now() < busyUntil;
    }

    /** Draws one side of the score; {@code text} is what the side shows when nothing rolls. */
    void drawSide(Canvas c, IslandItem item, int surface, boolean home, String text, Paint paint, float left, float baseline) {
        Change change = changes.get(item.key);
        if (change == null || !text.equals(home ? change.to.home : change.to.away)) {
            c.drawText(text, left, baseline, paint);
            return;
        }
        drawNumber(c, home ? change.from.home : change.from.away, text, paint, left, baseline, progress(change, surface, paint));
    }

    /** Draws a whole score such as "2 - 1"; the text around the two numbers never moves. */
    void drawWhole(Canvas c, IslandItem item, int surface, String text, Paint paint, float left, float baseline) {
        Change change = changes.get(item.key);
        int awayAt = change == null ? -1 : text.length() - change.to.away.length();
        if (change == null || awayAt <= change.to.home.length() || !text.startsWith(change.to.home) || !text.endsWith(change.to.away)
                || !change.to.equals(SportsScore.of(item))) {
            c.drawText(text, left, baseline, paint);
            return;
        }
        float progress = progress(change, surface, paint);
        if (progress >= 1.0f) {
            c.drawText(text, left, baseline, paint);
            return;
        }
        int homeEnd = change.to.home.length();
        drawNumber(c, change.from.home, change.to.home, paint, left, baseline, progress);
        c.drawText(text, homeEnd, awayAt, left + paint.measureText(text, 0, homeEnd), baseline, paint);
        drawNumber(c, change.from.away, change.to.away, paint, left + paint.measureText(text, 0, awayAt), baseline, progress);
    }

    /** 0 while the surface still waits to be seen, 1 once its roll is over. */
    private float progress(Change change, int surface, Paint paint) {
        long now = IslandView.now();
        if (change.start[surface] == 0) {
            if (now - change.at >= WAIT_MS) return 1.0f;
            if (paint.getAlpha() < SEEN_ALPHA) {
                keepDrawing(now + KEEP_DRAWING_MS);
                return 0.0f;
            }
            change.start[surface] = now;
        }
        float progress = (now - change.start[surface]) / (float) IslandView.ROLL_MS;
        if (progress < 1.0f) keepDrawing(change.start[surface] + IslandView.ROLL_MS);
        return Math.min(1.0f, progress);
    }

    private void keepDrawing(long until) {
        if (until > busyUntil) {
            busyUntil = until;
            view.scheduleFrame();
        }
    }

    /** Digits are matched from the right, so "9" becoming "10" rolls the 9 into the 0. */
    private void drawNumber(Canvas c, String from, String to, Paint paint, float left, float baseline, float progress) {
        if (progress >= 1.0f || from.equals(to)) {
            c.drawText(to, left, baseline, paint);
            return;
        }
        paint.getFontMetrics(metrics);
        int shift = to.length() - from.length();
        float x = left;
        for (int i = 0; i < to.length(); i++) {
            char old = i - shift >= 0 ? from.charAt(i - shift) : ' ';
            float cell = paint.measureText(to, i, i + 1);
            if (old == to.charAt(i)) c.drawText(to, i, i + 1, x, baseline, paint);
            else DigitClock.drawRoll(c, paint, metrics, old, to, i, x, x, cell, baseline, 1.0f, progress);
            x += cell;
        }
    }
}
