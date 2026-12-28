package dev.android.dynamicisland.island.view;

import static org.junit.Assert.*;

import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import dev.android.dynamicisland.island.graphics.StarburstIcon;
import dev.android.dynamicisland.island.model.IslandItem;
import dev.android.dynamicisland.island.model.Plan;
import dev.android.dynamicisland.island.view.card.CardBody;
import dev.android.dynamicisland.island.view.card.PlanBody;
import dev.android.dynamicisland.settings.ModuleSettings;
import dev.android.dynamicisland.testutil.RenderCapture;
import java.io.File;
import java.util.Arrays;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.RuntimeEnvironment;
import org.robolectric.annotation.Config;
import org.robolectric.annotation.GraphicsMode;
import org.robolectric.util.ReflectionHelpers;

@RunWith(RobolectricTestRunner.class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = 35, qualifiers = "xhdpi")
public class PlanBodyTest {
    private final Context context = RuntimeEnvironment.getApplication();

    private CardBody body(String now, String[] steps, int... states) {
        ModuleSettings.configurePreview(context.getSharedPreferences("plan", 0));
        IslandView view = new IslandView(context, IslandHost.NONE);
        view.setGeometry(720, 360, 80, 48, false);
        IslandItem item = new IslandItem("event:assistant:test");
        item.kind = IslandItem.Kind.EVENT;
        item.eventLayout = IslandItem.EventLayout.STATUS;
        item.title = "Claude";
        item.icon = new StarburstIcon(0xFFD97757);
        item.plan = new Plan(steps, states, now);
        BodyFactory factory = ReflectionHelpers.getField(view, "bodies");
        return factory.create(item, 720, false);
    }

    @Test public void showsEveryStepAndTurnsOnlyWhileOneIsUnderWay() throws Exception {
        String[] steps = {"Vedere come le card leggono le due app", "Trovare il formato del piano",
                "Mostrare piano e fase nella card", "Lanciare test e compilazione", "Provare sul telefono"};
        CardBody plan = body("Trovando il formato del piano", steps, 3, 2, 1, 1, 1);
        assertTrue(plan instanceof PlanBody);
        assertTrue(plan.animating(0));
        assertFalse(body(null, steps, 3, 3, 3, 3, 3).animating(0));
        assertTrue(plan.h > body(null, Arrays.copyOf(steps, 2), 3, 2).h);
        Bitmap bitmap = Bitmap.createBitmap(720, Math.round(plan.h), Bitmap.Config.ARGB_8888);
        Canvas canvas = new Canvas(bitmap);
        canvas.drawColor(0xFF141416);
        plan.draw(canvas, 0, 0, 1, 5000);
        RenderCapture.write(bitmap, new File("build/render/plan.png"));
    }

    @Test public void aVeryLongPlanStaysOnTheScreen() {
        String[] steps = new String[40];
        int[] states = new int[40];
        Arrays.fill(steps, "Step");
        Arrays.fill(states, Plan.TODO);
        assertTrue(body("Now", steps, states).h < 1200);
    }
}
