package dev.android.dynamicisland.island;

import dev.android.dynamicisland.island.model.IslandItem;
import dev.android.dynamicisland.island.model.SportsScore;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/** Optional: the card of a match opens for a moment when its score changes, and only then. Main thread only. */
final class ScoreOpens {
    static final long SHOW_MS = 5000;
    /** A change that could not be shown by then (another card is open, the shade is down) is old news. */
    private static final long WAIT_MS = 8000;

    private final Map<String, SportsScore> last = new HashMap<>();
    private final Map<String, Long> waiting = new HashMap<>();

    /** @return the match to open now, or null; it is offered again until {@link #opened} or it is old. */
    IslandItem next(List<IslandItem> shown, boolean enabled, long now) {
        Set<String> live = new HashSet<>();
        for (IslandItem item : shown) {
            if (item == null || !item.hasTeams()) continue;
            live.add(item.key);
            SportsScore score = SportsScore.of(item);
            if (score == null) continue; // "HT" for a while: the score before it is still the one to compare with
            SportsScore before = last.put(item.key, score);
            if (enabled && before != null && !before.equals(score)) waiting.put(item.key, now + WAIT_MS);
        }
        last.keySet().retainAll(live); // a match that comes back is not a change
        waiting.keySet().retainAll(live);
        if (!enabled) waiting.clear();
        waiting.values().removeIf(until -> now > until);
        for (IslandItem item : shown) if (item != null && waiting.containsKey(item.key)) return item;
        return null;
    }

    void opened(IslandItem item) { waiting.remove(item.key); }
}
