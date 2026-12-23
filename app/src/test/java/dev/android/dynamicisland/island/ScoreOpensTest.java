package dev.android.dynamicisland.island;

import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertSame;

import android.graphics.drawable.ColorDrawable;
import dev.android.dynamicisland.island.model.IslandItem;
import dev.android.dynamicisland.island.model.SportsScore;
import java.util.List;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.annotation.Config;

/** The card of a match opens for a changed score and for nothing else (#72). */
@RunWith(RobolectricTestRunner.class)
@Config(sdk = 35)
public class ScoreOpensTest {
    private static IslandItem match(String text) {
        IslandItem item = new IslandItem("oa:match");
        item.leftImage = new ColorDrawable(0xffff0000);
        item.rightImage = new ColorDrawable(0xff0000ff);
        item.trailing = IslandItem.Trailing.TEXT;
        item.trailingText = text;
        return item;
    }

    @Test public void onlyAChangedScoreOpensTheCardAndOnlyOnce() {
        ScoreOpens policy = new ScoreOpens();
        assertNull("the first sight of a match is no goal", policy.next(List.of(match("0-0")), true, 0));
        assertNull(policy.next(List.of(match("0 - 0")), true, 1));
        IslandItem goal = match("1-0");
        assertSame(goal, policy.next(List.of(goal), true, 2));
        assertSame("offered until it was opened", goal, policy.next(List.of(goal), true, 3));
        policy.opened(goal);
        assertNull(policy.next(List.of(goal), true, 4));
        assertNotNull("a goal taken back is a change too", policy.next(List.of(match("0-0")), true, 5));
    }

    @Test public void aClockOrAPhaseIsNoScore() {
        ScoreOpens policy = new ScoreOpens();
        assertNull(policy.next(List.of(match("45:12")), true, 0));
        assertNull(policy.next(List.of(match("45:13")), true, 1));
        assertNull(policy.next(List.of(match("2-1")), true, 2));
        assertNull(policy.next(List.of(match("HT")), true, 3));
        assertNull("the same score after the break", policy.next(List.of(match("2-1")), true, 4));
        assertNotNull(SportsScore.of(match("2:1")));
        assertNull(SportsScore.of(match("-")));
        IslandItem order = new IslandItem("oa:order");
        order.trailing = IslandItem.Trailing.TEXT;
        order.trailingText = "2-1";
        assertNull("no teams, no match", SportsScore.of(order));
    }

    @Test public void offOldOrGoneMatchesDoNotOpen() {
        ScoreOpens policy = new ScoreOpens();
        policy.next(List.of(match("0-0")), false, 0);
        assertNull(policy.next(List.of(match("1-0")), false, 1));
        assertNull("switching it on does not open what happened before", policy.next(List.of(match("1-0")), true, 2));
        assertNotNull(policy.next(List.of(match("2-0")), true, 3));
        assertNull("too late to be news", policy.next(List.of(match("2-0")), true, 9000));
        policy.next(List.of(), true, 9001);
        assertNull("a match that comes back is not a change", policy.next(List.of(match("3-0")), true, 9002));
    }
}
