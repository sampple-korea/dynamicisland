package dev.android.dynamicisland.island;

import dev.android.dynamicisland.island.model.IslandItem;
import dev.android.dynamicisland.island.model.Plan;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/** An assistant's card opens for a moment when its plan starts a step, but not over the assistant itself. Main thread only. */
final class PlanOpens {
    /** A step that could not be shown by then (another card is open, the shade is down) is old news. */
    private static final long WAIT_MS = 8000;

    private final Map<String, String> last = new HashMap<>();
    private final Map<String, Long> waiting = new HashMap<>();

    /** @return the plan to open now, or null; it is offered again until {@link #opened} or it is old. */
    IslandItem next(List<IslandItem> shown, String foreground, long now) {
        Set<String> live = new HashSet<>();
        for (IslandItem item : shown) {
            if (item == null || item.plan == null) continue;
            live.add(item.key);
            Plan plan = item.plan;
            int at = plan.current();
            // between two steps none is under way: the next one is news when it starts
            if (at >= 0 && plan.states()[at] == Plan.DOING) {
                String step = at + " " + plan.steps()[at];
                if (!step.equals(last.put(item.key, step))) waiting.put(item.key, now + WAIT_MS);
            }
            if (item.packageName != null && item.packageName.equals(foreground)) waiting.remove(item.key);
        }
        last.keySet().retainAll(live);
        waiting.keySet().retainAll(live);
        waiting.values().removeIf(until -> now > until);
        for (IslandItem item : shown) if (item != null && waiting.containsKey(item.key)) return item;
        return null;
    }

    void opened(IslandItem item) { waiting.remove(item.key); }
}
