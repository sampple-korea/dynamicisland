package dev.android.dynamicisland.island;

import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertSame;

import dev.android.dynamicisland.island.model.IslandItem;
import dev.android.dynamicisland.island.model.Plan;
import java.util.List;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.annotation.Config;

/** The card of a plan opens for each step that starts, and never while its app is in front. */
@RunWith(RobolectricTestRunner.class)
@Config(sdk = 35)
public class PlanOpensTest {
    private static final String APP = "com.anthropic.claude", HOME = "launcher";

    private static IslandItem plan(int... states) {
        IslandItem item = new IslandItem("event:assistant:" + APP);
        item.packageName = APP;
        item.plan = new Plan(new String[] {"Read", "Write"}, states, null);
        return item;
    }

    @Test public void eachStepThatStartsOpensTheCardOnce() {
        PlanOpens policy = new PlanOpens();
        IslandItem first = plan(Plan.DOING, Plan.TODO);
        assertSame(first, policy.next(List.of(first), HOME, 0));
        assertSame("offered until it was opened", first, policy.next(List.of(first), HOME, 1));
        policy.opened(first);
        assertNull(policy.next(List.of(first), HOME, 2));
        assertNull("no step under way", policy.next(List.of(plan(Plan.DONE, Plan.TODO)), HOME, 3));
        IslandItem second = plan(Plan.DONE, Plan.DOING);
        assertSame(second, policy.next(List.of(second), HOME, 4));
        assertNull("too late to be news", policy.next(List.of(second), HOME, 9000));
    }

    @Test public void theAppInFrontKeepsItsCardClosed() {
        PlanOpens policy = new PlanOpens();
        assertNull(policy.next(List.of(plan(Plan.DOING, Plan.TODO)), APP, 0));
        assertNull("leaving the app is not a new step", policy.next(List.of(plan(Plan.DOING, Plan.TODO)), HOME, 1));
        IslandItem second = plan(Plan.DONE, Plan.DOING);
        assertSame(second, policy.next(List.of(second), HOME, 2));
        assertNull("the app came to front before it opened", policy.next(List.of(second), APP, 3));
        assertNull(policy.next(List.of(second), HOME, 4));
    }

    @Test public void anItemWithoutAPlanNeverOpens() {
        IslandItem item = plan(Plan.DOING, Plan.TODO);
        item.plan = null;
        assertNull(new PlanOpens().next(List.of(item), HOME, 0));
    }
}
