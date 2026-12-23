package dev.android.dynamicisland.island.model;

import java.util.Objects;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * The two numbers of a live score such as "2 - 1". Stricter than what the pill splits between two logos: a match
 * clock ("45:12"), a phase ("HT") or a single number is no score, so none of them can look like a goal.
 */
public final class SportsScore {
    private static final Pattern NUMBERS = Pattern.compile("(\\d{1,3})\\s*([-–—:])\\s*(\\d{1,3})");

    public final String home;
    public final String away;

    private SportsScore(String home, String away) {
        this.home = home;
        this.away = away;
    }

    /** The score {@code item} shows between its two team logos, or null when it shows none. */
    public static SportsScore of(IslandItem item) {
        if (item == null || !item.hasTeams() || item.trailing != IslandItem.Trailing.TEXT) return null;
        return parse(item.trailingText);
    }

    static SportsScore parse(CharSequence text) {
        if (text == null) return null;
        Matcher m = NUMBERS.matcher(text.toString().trim());
        if (!m.matches()) return null;
        // "45:12" can be a score, but it is far more often a clock, which changes every second
        if (":".equals(m.group(2)) && m.group(3).length() == 2) return null;
        return new SportsScore(m.group(1), m.group(3));
    }

    @Override public boolean equals(Object other) {
        return other instanceof SportsScore && home.equals(((SportsScore) other).home) && away.equals(((SportsScore) other).away);
    }

    @Override public int hashCode() { return Objects.hash(home, away); }

    @Override public String toString() { return home + "-" + away; }
}
