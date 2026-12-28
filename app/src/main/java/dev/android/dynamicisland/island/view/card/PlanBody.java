package dev.android.dynamicisland.island.view.card;

import android.graphics.Canvas;
import android.graphics.DashPathEffect;
import android.graphics.Paint;
import android.graphics.Path;
import android.text.StaticLayout;
import dev.android.dynamicisland.island.graphics.Colors;
import dev.android.dynamicisland.island.model.IslandItem;
import dev.android.dynamicisland.island.model.Plan;
import dev.android.dynamicisland.island.view.IslandView;
import dev.android.dynamicisland.settings.ModuleSettings;

/** An assistant's plan: what it is doing on top, then every step with a tick, a turning ring or a dashed one. */
public final class PlanBody extends CardBody {
    /** shortcut: a longer plan shows this many steps around the current one, as cards do not scroll. */
    private static final int MAX_STEPS = 14;
    private static final long TURN_MS = 1100;

    private final StaticLayout now;
    private final StaticLayout[] steps;
    private final int first;
    private final float pad, mark, ring, gap;
    private final Paint line = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final DashPathEffect dashes;
    private final Path tick = new Path();

    public PlanBody(IslandView owner, IslandItem item, float width) {
        super(owner, item, width);
        pad = owner.dp(18);
        mark = item.icon == null ? 0 : owner.dp(22);
        ring = owner.dp(15);
        gap = owner.dp(9);
        Plan plan = item.plan;
        now = IslandView.layout(plan.now() != null ? plan.now() : item.title, owner.bodyPaint,
                Math.max(1, Math.round(width - pad * 2 - mark - owner.dp(12))), 2);
        int count = Math.min(MAX_STEPS, plan.steps().length);
        first = Math.max(0, Math.min(plan.current() - count / 2, plan.steps().length - count));
        steps = new StaticLayout[count];
        float height = pad * 2 + Math.max(mark, now.getHeight()) + owner.dp(3);
        for (int i = 0; i < count; i++) {
            steps[i] = IslandView.layout(plan.steps()[first + i], owner.bodyPaint,
                    Math.max(1, Math.round(width - pad * 2 - ring - owner.dp(10))), 2);
            height += gap + steps[i].getHeight();
        }
        h = height;
        line.setStyle(Paint.Style.STROKE);
        line.setStrokeCap(Paint.Cap.ROUND);
        line.setStrokeWidth(owner.dp(1.5f));
        float dash = (float) Math.PI * (ring - line.getStrokeWidth()) / 16;
        dashes = new DashPathEffect(new float[] {dash, dash}, 0);
    }

    @Override public boolean animating(long time) { return !ModuleSettings.stillIcons() && doing(); }

    private boolean doing() {
        for (int state : item.plan.states()) if (state == Plan.DOING) return true;
        return false;
    }

    @Override public void draw(Canvas canvas, float x, float y, float alpha, long elapsed) {
        float a = alpha * rowAlpha(elapsed, 0), top = y + pad, head = Math.max(mark, now.getHeight());
        text(canvas, now, Colors.WHITE, x + pad, top + (head - now.getHeight()) / 2, a);
        if (mark > 0) owner.drawLeading(canvas, item, x + w - pad - mark, top + head / 2, mark, a);
        top += head + owner.dp(3);
        for (int i = 0; i < steps.length; i++) {
            top += gap;
            int state = item.plan.states()[first + i];
            float rowAlpha = alpha * rowAlpha(elapsed, i + 1);
            drawState(canvas, state, x + pad + ring / 2, top + steps[i].getHeight() / 2f, rowAlpha);
            text(canvas, steps[i], state == Plan.DOING ? Colors.WHITE : Colors.TEXT_SECONDARY, x + pad + ring + owner.dp(10), top, rowAlpha);
            top += steps[i].getHeight();
        }
    }

    private void text(Canvas canvas, StaticLayout layout, int color, float x, float y, float alpha) {
        owner.bodyPaint.setColor(Colors.withAlpha(color, alpha));
        IslandView.drawLayout(canvas, layout, x, y);
    }

    private void drawState(Canvas canvas, int state, float cx, float cy, float alpha) {
        float r = (ring - line.getStrokeWidth()) / 2;
        line.setPathEffect(state == Plan.DOING || state == Plan.DONE ? null : dashes);
        line.setColor(Colors.withAlpha(state == Plan.DOING ? Colors.WHITE : Colors.TEXT_SECONDARY, alpha));
        if (state == Plan.DOING) {
            float turn = ModuleSettings.stillIcons() ? 0 : IslandView.now() % TURN_MS * 360f / TURN_MS;
            canvas.drawArc(cx - r, cy - r, cx + r, cy + r, turn - 90, 270, false, line);
        } else if (state == Plan.DONE) {
            owner.fillPaint.setColor(Colors.withAlpha(Colors.TEXT_SECONDARY, alpha));
            canvas.drawCircle(cx, cy, ring / 2, owner.fillPaint);
            tick.rewind();
            tick.moveTo(cx - r * 0.42f, cy + r * 0.04f);
            tick.lineTo(cx - r * 0.1f, cy + r * 0.36f);
            tick.lineTo(cx + r * 0.46f, cy - r * 0.32f);
            line.setColor(Colors.withAlpha(Colors.BLACK, alpha));
            canvas.drawPath(tick, line);
        } else {
            canvas.drawCircle(cx, cy, r, line);
        }
    }
}
