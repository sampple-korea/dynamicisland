package dev.android.dynamicisland.island;

import android.content.Context;
import android.graphics.Rect;
import android.graphics.RectF;
import android.os.Handler;
import android.view.DisplayCutout;
import android.view.View;
import dev.android.dynamicisland.island.feedback.AudioLevels;
import dev.android.dynamicisland.island.graphics.Spring;
import dev.android.dynamicisland.island.view.IslandHost;
import dev.android.dynamicisland.island.view.IslandView;
import dev.android.dynamicisland.island.window.ExitAnimationBridge;
import dev.android.dynamicisland.island.window.IslandWindow;
import dev.android.dynamicisland.island.window.StatusBarIconFader;
import dev.android.dynamicisland.settings.ModuleSettings;
import dev.android.dynamicisland.xposed.Diagnostics;
import dev.android.dynamicisland.xposed.XLog;
import dev.android.dynamicisland.xposed.hooks.HideDuplicated;
import java.util.LinkedHashSet;
import java.util.Set;

/**
 * Where the island lives: creates the overlay window once the status bar exists, keeps its
 * geometry in step with the display and decides from the System UI state whether the island may be
 * visible at all.
 */
final class IslandPlacement {
    /** If the status bar never reports attaching, the window is created without it after this long. */
    private static final long WINDOW_FALLBACK_MS = 15_000L;
    /** After unlocking, the island stays hidden this long and then reveals itself with an animation. */
    private static final long UNLOCK_REVEAL_DELAY_MS = 200;

    // StatusBarState values as reported by SystemUI.
    private static final int BAR_STATE_SHADE = 0;
    private static final int BAR_STATE_KEYGUARD = 1;
    private static final int BAR_STATE_SHADE_LOCKED = 2;

    /** The camera hole is only used when its centre is this close (dp) to the screen centre. */
    private static final float CUTOUT_CENTER_TOLERANCE_DP = 10.0f;
    /** The visible part of the camera hole as a fraction of its bounding box. */
    private static final float CUTOUT_VISIBLE_RATIO = 0.78f;
    /** Screens at least this wide (dp, short side) are treated as tablets. */
    /** How far in from the edge the island sits for the left and right positions, as a fraction of the screen width. */
    private static final float PILL_SIDE_FRACTION = 0.25f;
    /** Phones in landscape (wider than this aspect ratio) hide the island. */
    private static final float LANDSCAPE_ASPECT = 1.2f;
    /** Extra window height (dp) below the status bar centre so the resting pill and its shadow fit. */
    private static final float WINDOW_EXTRA_HEIGHT_DP = 55.0f;
    private static final float FALLBACK_STATUS_BAR_HEIGHT_DP = 30.0f;
    /** Vertical centre of the pill inside the status bar, as a fraction of its height. */
    private static final float STATUS_BAR_CENTER_RATIO = 0.53f;
    // Fallbacks (dp) for the exit-animation targets before the real geometry is known.
    private static final float MIN_EXIT_TARGET_WIDTH_DP = 90.0f;
    private static final float MIN_EXIT_TARGET_HEIGHT_DP = 30.0f;
    private static final float FALLBACK_CENTER_Y_PORTRAIT_DP = 22.0f;
    private static final float FALLBACK_CENTER_Y_LANDSCAPE_DP = 15.0f;

    private final Context ctx;
    private final float density;
    private final Handler main;
    private final IslandHost host;
    private final IslandWindow.Listener windowListener;
    private final ExitAnimationBridge exit;
    private final StatusBarIconFader fader;
    private final AudioLevels audio;

    // Null until the status bar exists.
    private View statusBarView;
    private IslandView view;
    private IslandWindow window;

    // System UI state that decides whether the island may be shown.
    private int barState;
    private boolean dozing;
    private boolean sleeping, sleepExitVisible, sleepFinished, wakefulnessKnown;
    private boolean lastSuppressed;
    private boolean lastOriginalHiding;
    private int statusBarWindowState;
    private boolean landscapeSuppressed;
    private boolean portrait;
    /** Unlock just happened: the island stays hidden until the reveal timer fires. */
    private boolean revealPending;

    private int neededHeight;
    private float centerYPortrait = -1.0f;
    private float centerYLandscape = -1.0f;
    /** The turned island's centre, in from the edge with the camera (its own upright y). */
    private float sidewaysCentreY;
    /** The side camera on the screen and the screen's size, for opening the cards there. */
    private float sideHoleX, sideHoleY, sideHoleR;
    private int sideScreenW, sideScreenH;
    private final float[] cardSpan = new float[4];
    /** Where the upright island sits while its cards are open at the side camera. */
    private float openOffsetX, openOffsetY;
    /** The cards growing out of the side camera, or shrinking back into it. */
    private android.animation.ValueAnimator openMotion;
    private static final long GROW_FROM_CAMERA_MS = 260;
    private static final long SHRINK_TO_CAMERA_MS = 200;
    /** How small the cards are at the camera, at the start of growing and the end of shrinking. */
    private static final float AT_CAMERA_SCALE = 0.3f;
    /** Room kept between open cards and the screen's top or bottom edge. */
    private static final float OPEN_CARD_MARGIN_DP = 8.0f;
    /** Packages whose chips the launcher animates into the island, from the last refresh. */
    private Set<String> exitPackages = new LinkedHashSet<>();
    private final RectF scratch = new RectF();
    private final int[] screenPos = new int[2];

    private final Runnable revealTimer = this::onRevealDelayElapsed;
    private final View.OnLayoutChangeListener statusBarLayoutListener;

    IslandPlacement(Context ctx, Handler main, ClassLoader classLoader, IslandHost host,
            IslandWindow.Listener windowListener, AudioLevels audio) {
        this.ctx = ctx;
        this.main = main;
        this.host = host;
        this.windowListener = windowListener;
        this.audio = audio;
        statusBarLayoutListener = (v, l, t, r, b, ol, ot, or, ob) -> main.post(this::updateGeometry);
        density = ctx.getResources().getDisplayMetrics().density;
        exit = new ExitAnimationBridge(classLoader);
        fader = new StatusBarIconFader(density);
    }

    // ---- accessors -----------------------------------------------------------------------------

    IslandView view() {
        return view;
    }

    IslandWindow window() {
        return window;
    }

    View statusBar() {
        return statusBarView;
    }

    /** True when both the window and its view exist. */
    boolean ready() {
        return window != null && view != null;
    }

    // ---- status bar and window -----------------------------------------------------------------

    void scheduleFallbackWindow() {
        main.postDelayed(this::createWindowWithoutStatusBar, WINDOW_FALLBACK_MS);
    }

    private void createWindowWithoutStatusBar() {
        if (window == null) {
            XLog.i("status bar view never attached, creating the island window without it");
            Diagnostics.fact("window", "created by fallback timer (status bar view not seen)");
            ensureWindow(true);
        }
    }

    void statusBarAttached(View statusBar) {
        if (statusBarView == statusBar) {
            return;
        }
        if (statusBarView != null) {
            statusBarView.removeOnLayoutChangeListener(statusBarLayoutListener);
        }
        statusBarView = statusBar;
        statusBar.addOnLayoutChangeListener(statusBarLayoutListener);
        fader.attach(statusBar);
        ensureWindow(false);
        updateGeometry();
    }

    void statusBarDetached(View statusBar) {
        if (statusBarView != statusBar) {
            return;
        }
        statusBar.removeOnLayoutChangeListener(statusBarLayoutListener);
        fader.detach();
        statusBarView = null;
    }

    void ensureWindow(boolean withoutStatusBar) {
        if (window != null || (statusBarView == null && !withoutStatusBar)) {
            return;
        }
        try {
            window = new IslandWindow(ctx, host, windowListener);
            view = window.view;
            window.setShown(false);
            updateGeometry();
            window.attach();
            if (!window.isAdded()) {
                XLog.event("island window could not be added, retrying on the next refresh");
                window = null;
                view = null;
                return;
            }
            view.setSleeping(sleeping);
            if (sleeping && sleepFinished) view.finishSleeping();
            updateSuppression();
            Diagnostics.fact("window", "created");
        } catch (Throwable t) {
            XLog.e("island window creation failed", t);
            window = null;
            view = null;
        }
    }

    // ---- system state --------------------------------------------------------------------------

    /** @param state SystemUI StatusBarState: 0 shade, 1 keyguard, 2 locked shade */
    /** Told when the keyguard goes away (set by the controller; used for the unlock notice). */
    private Runnable onUnlocked;

    void setOnUnlocked(Runnable listener) {
        onUnlocked = listener;
    }

    void setBarState(int state) {
        if (barState == state) {
            return;
        }
        boolean wasLocked = barState == BAR_STATE_KEYGUARD || barState == BAR_STATE_SHADE_LOCKED;
        XLog.event("status bar state " + barState + " -> " + state);
        barState = state;
        if (wasLocked && state == BAR_STATE_SHADE) {
            if (onUnlocked != null) onUnlocked.run();
            revealPending = true;
            main.removeCallbacks(revealTimer);
            main.postDelayed(revealTimer, UNLOCK_REVEAL_DELAY_MS);
        }
        updateSuppression();
    }

    void setDozing(boolean value) {
        if (dozing != value) {
            XLog.event("dozing " + value);
            dozing = value;
            // Fallback on builds without an early wakefulness callback.
            if (!wakefulnessKnown || (!value && sleeping && sleepFinished)) transitionSleeping(value);
            if (value && sleeping) sleepFinished = true;
            if (!value && revealPending && !sleeping && barState == BAR_STATE_SHADE) {
                main.removeCallbacks(revealTimer);
                main.postDelayed(revealTimer, UNLOCK_REVEAL_DELAY_MS);
            }
            updateSuppression();
        }
    }

    void setSleeping(boolean value) {
        wakefulnessKnown = true;
        transitionSleeping(value);
    }

    private void transitionSleeping(boolean value) {
        if (sleeping == value) return;
        sleeping = value;
        XLog.event("sleep transition " + (value ? "closing" : "waking"));
        main.removeCallbacks(revealTimer);
        if (value) {
            sleepFinished = false;
            revealPending = false;
            sleepExitVisible = view != null && !lastSuppressed && !view.isFullyHidden();
            if (view != null) view.setSleeping(true);
            updateSuppression();
        } else {
            boolean cancelled = sleepExitVisible && !sleepFinished && !dozing && barState == BAR_STATE_SHADE;
            sleepExitVisible = false;
            // Also cover swipe/no-lock devices, which may never emit a keyguard -> shade change.
            revealPending = !cancelled;
            updateSuppression();
            if (view != null) view.setSleeping(false);
            if (revealPending && !dozing && barState == BAR_STATE_SHADE) main.postDelayed(revealTimer, UNLOCK_REVEAL_DELAY_MS);
        }
        updateOriginalVisibility();
    }

    void finishSleeping() {
        setSleeping(true);
        sleepFinished = true;
        if (view != null) view.finishSleeping();
        if (window != null) window.stopBackdropSampling();
        onFrame();
    }

    void setStatusBarWindowState(int state) {
        if (statusBarWindowState != state) {
            statusBarWindowState = state;
            updateSuppression();
        }
    }

    private void onRevealDelayElapsed() {
        if (sleeping || dozing || barState != BAR_STATE_SHADE) return;
        revealPending = false;
        updateSuppression();
        if (view != null) {
            view.reveal();
        }
    }

    void updateSuppression() {
        if (view == null) {
            return;
        }
        boolean locked = barState == BAR_STATE_KEYGUARD || barState == BAR_STATE_SHADE_LOCKED;
        boolean landscapeShown = ModuleSettings.showInLandscape();
        boolean fullscreen = statusBarWindowState != 0
                && !(portrait ? ModuleSettings.showInFullscreen() : landscapeShown);
        boolean suppressed = ((locked || dozing) && !(sleeping && sleepExitVisible))
                || (fullscreen && !(sleeping && sleepExitVisible)) || (landscapeSuppressed && !landscapeShown) || revealPending;
        if (suppressed != lastSuppressed) {
            lastSuppressed = suppressed;
            XLog.event("island " + (suppressed ? "hidden" : "shown") + " (keyguard=" + locked + " dozing=" + dozing + " sleeping=" + sleeping + " fullscreen=" + fullscreen
                    + " landscape=" + landscapeSuppressed + " unlockReveal=" + revealPending + ")");
        }
        view.setSuppressed(suppressed);
        updateOriginalVisibility();
        onFrame();
    }

    private void updateOriginalVisibility() {
        boolean hiding = view != null && !view.isSuppressedNow();
        if (hiding != lastOriginalHiding) {
            lastOriginalHiding = hiding;
            main.post(HideDuplicated::rebuild);
        }
    }

    // ---- geometry ------------------------------------------------------------------------------

    void updateGeometry() {
        if (window == null) {
            return;
        }
        Rect bounds = window.windowBounds();
        int width = bounds.width();
        int height = bounds.height();
        if (width <= 0 || height <= 0) {
            return;
        }
        portrait = height > width;
        // a foldable's unfolded screen can keep its own position: say which screen this is before reading it
        ModuleSettings.setLargeScreen(ModuleSettings.isLargeScreen(width, height, density));
        if (updateSideways(width, height)) {
            return;
        }
        float centerX = pillCenterX(width);
        float centerY = pillCenterY();
        // where the camera hole is: found from the cutout, or set by hand (then the island grows from that spot)
        boolean onHole = ModuleSettings.pillAnchor() == ModuleSettings.ANCHOR_AUTO && ModuleSettings.pillXDp() == 0 && ModuleSettings.pillYDp() == 0;
        boolean manualHole = ModuleSettings.holeMode() == ModuleSettings.HOLE_MANUAL;
        float holeCenterX = (width / 2.0f) + (manualHole ? ModuleSettings.holeXDp() * density : 0.0f);
        float holeCenterY = statusBarCenterY() + (manualHole ? ModuleSettings.holeYDp() * density : 0.0f);
        if (onHole && manualHole) {
            centerX = holeCenterX;
            centerY = holeCenterY;
        }
        boolean landscape = width > height;
        if (landscape) {
            centerYLandscape = centerY;
        } else {
            centerYPortrait = centerY;
        }
        boolean tablet = ModuleSettings.isLargeScreen(width, height, density);
        landscapeSuppressed = !tablet && width > height * LANDSCAPE_ASPECT;
        boolean keepHole = !onHole && ModuleSettings.keepHoleWhenMoved();
        float holeD = 0.0f;
        float holeOffsetX = 0.0f;
        if (onHole || keepHole) {
            switch (ModuleSettings.holeMode()) {
                case ModuleSettings.HOLE_MANUAL:
                    holeD = ModuleSettings.holeDiameterDp() * density;
                    if (keepHole) holeOffsetX = holeCenterX - centerX;
                    break;
                case ModuleSettings.HOLE_NONE:
                    break;
                default:
                    Rect top = cameraCutout();
                    if (top != null && (keepHole || Math.abs(top.exactCenterX() - centerX) < density * CUTOUT_CENTER_TOLERANCE_DP)) {
                        holeD = Math.min(top.width(), top.height()) * CUTOUT_VISIBLE_RATIO;
                        if (keepHole) holeOffsetX = top.exactCenterX() - centerX;
                    }
                    break;
            }
        }
        view.setPillSize(ModuleSettings.pillHeightPercent(), ModuleSettings.pillMinWidthDp(), ModuleSettings.pillMaxWidthDp());
        view.setHoleTextPadding(ModuleSettings.holeTextPaddingDp());
        view.setGeometry(width, centerX, centerY, holeD, holeOffsetX, tablet);
        // while the settings page is open the hole set by hand is drawn as a ring, to line it up with the real camera
        boolean marker = manualHole && ModuleSettings.placementPreviewActive();
        view.setHoleMarker(marker ? holeCenterX : -1.0f, holeCenterY, ModuleSettings.holeDiameterDp() * density);
        applyWindowHeight();
        updateSuppression();
        pushExitTargets(false);
    }

    /**
     * In landscape with the camera in a hole on the left or right edge, and the option on, the island is drawn turned at
     * that camera, as it sits in portrait (#55). The geometry is then worked out as the portrait one: the screen's
     * short side is the width, the hole's place along the edge is the centre, its distance from the edge the height.
     *
     * @return true when the island is placed that way (the rest of {@link #updateGeometry} is for the upright island)
     */
    private boolean updateSideways(int width, int height) {
        boolean tablet = ModuleSettings.isLargeScreen(width, height, density);
        int edge = IslandWindow.SIDE_NONE;
        Rect hole = null;
        if (width > height && !tablet && ModuleSettings.landscapeAtCamera()) {
            DisplayCutout cutout = window.displayCutout();
            Rect left = cutout == null ? null : cutout.getBoundingRectLeft();
            Rect right = cutout == null ? null : cutout.getBoundingRectRight();
            if (left != null && !left.isEmpty()) {
                edge = IslandWindow.SIDE_LEFT;
                hole = left;
            } else if (right != null && !right.isEmpty()) {
                edge = IslandWindow.SIDE_RIGHT;
                hole = right;
            }
        }
        window.setSideways(edge);
        if (edge == IslandWindow.SIDE_NONE) {
            return false;
        }
        float[] centre = sidewaysCentre(edge, hole, width, height);
        sideHoleX = hole.exactCenterX();
        sideHoleY = hole.exactCenterY();
        sideHoleR = Math.min(hole.width(), hole.height()) * CUTOUT_VISIBLE_RATIO / 2f;
        sideScreenW = width;
        sideScreenH = height;
        float holeD;
        switch (ModuleSettings.holeMode()) {
            case ModuleSettings.HOLE_NONE:
                holeD = 0.0f;
                break;
            case ModuleSettings.HOLE_MANUAL:
                holeD = ModuleSettings.holeDiameterDp() * density;
                break;
            default:
                holeD = Math.min(hole.width(), hole.height()) * CUTOUT_VISIBLE_RATIO;
                break;
        }
        landscapeSuppressed = false; // the option exists because the island is wanted here
        view.setPillSize(ModuleSettings.pillHeightPercent(), ModuleSettings.pillMinWidthDp(), ModuleSettings.pillMaxWidthDp());
        view.setHoleTextPadding(ModuleSettings.holeTextPaddingDp());
        view.setGeometry(height, centre[0], centre[1], holeD, false);
        view.setHoleMarker(-1.0f, 0.0f, 0.0f);
        sidewaysCentreY = centre[1];
        applyWindowHeight();
        updateSuppression();
        return true;
    }

    /** The island's centre in its own upright coordinates: x along the edge the camera is on, y in from that edge. */
    static float[] sidewaysCentre(int edge, Rect hole, int screenWidth, int screenHeight) {
        if (edge == IslandWindow.SIDE_LEFT) {
            // the phone's top is on the left: upright x runs from the bottom of the screen to its top
            return new float[] {screenHeight - hole.exactCenterY(), hole.exactCenterX()};
        }
        return new float[] {hole.exactCenterY(), screenWidth - hole.exactCenterX()};
    }

    /** Cards opening on the island at a side camera are drawn upright; called before their first frame. */
    void onExpandedChanged(boolean expanded) {
        if (window == null || window.sideways() == IslandWindow.SIDE_NONE) {
            return;
        }
        if (expanded) {
            boolean fresh = !window.isUprightWhileOpen();
            window.setUprightWhileOpen(true);
            placeOpenCards();
            applyWindowHeight();
            // iMotion's cards morph out of the pill at the camera themselves; the stack's grow out of the camera
            if (fresh && !view.usesIMotion()) moveAtCamera(true);
            else stopMotionAtCamera();
        } else if (window.isUprightWhileOpen()) {
            if (view.usesIMotion()) {
                // the cards fold back into the pills at the camera; the pill turns back once they are gone
                main.removeCallbacks(turnBack);
                main.postDelayed(turnBack, Spring.paced(IMOTION_TURN_BACK_MS));
            } else {
                moveAtCamera(false); // the stack shrinks back into the camera; the pill turns back once it is gone
            }
        }
    }

    /** The open cards grow out of (or shrink into) the side camera while they fade in (or out); the pills stay. */
    private void moveAtCamera(boolean growing) {
        stopMotionAtCamera();
        // the pivot in the island's own coordinates: the window maps it through its offset
        float px = sideHoleX - openOffsetX;
        float py = sideHoleY - openOffsetY;
        android.animation.ValueAnimator motion = android.animation.ValueAnimator.ofFloat(0f, 1f);
        motion.setDuration(Spring.paced(growing ? GROW_FROM_CAMERA_MS : SHRINK_TO_CAMERA_MS));
        motion.setInterpolator(growing ? new android.view.animation.DecelerateInterpolator(1.6f)
                : new android.view.animation.AccelerateInterpolator(1.4f));
        motion.addUpdateListener(animation -> {
            float t = (float) animation.getAnimatedValue();
            if (window != null) window.setCardsMotion(growing ? t : 1f - t, AT_CAMERA_SCALE, px, py);
        });
        if (window != null) window.setCardsMotion(growing ? 0f : 1f, AT_CAMERA_SCALE, px, py);
        if (!growing) {
            motion.addListener(new android.animation.AnimatorListenerAdapter() {
                private boolean cancelled;

                @Override public void onAnimationCancel(android.animation.Animator animation) {
                    cancelled = true;
                }

                @Override public void onAnimationEnd(android.animation.Animator animation) {
                    // shrunk away: the pill goes back to the camera even if a card is still folding out of sight
                    if (!cancelled) main.postDelayed(IslandPlacement.this::turnBackAfterShrink, Spring.paced(TURN_BACK_GRACE_MS));
                }
            });
        }
        openMotion = motion;
        motion.start();
    }

    /** At most this long after iMotion's cards start folding back the pill turns back at the camera. */
    private static final long IMOTION_TURN_BACK_MS = 900;
    private final Runnable turnBack = this::turnBackAfterShrink;

    /** At most this long after shrinking into the camera the pill turns back there, cards gone or not. */
    private static final long TURN_BACK_GRACE_MS = 250;

    private void turnBackAfterShrink() {
        if (window != null && view != null && window.isUprightWhileOpen() && !view.isExpanded()) {
            window.setUprightWhileOpen(false);
            stopMotionAtCamera();
            applyWindowHeight();
        }
    }

    /** Ends a grow or shrink at the camera and shows the window as it is. */
    private void stopMotionAtCamera() {
        if (openMotion != null) {
            openMotion.cancel();
            openMotion = null;
        }
        if (window != null) window.setCardsMotion(1f, 1f, 0f, 0f);
    }

    /**
     * Like the island on a phone whose camera is on the side (iPhone Duo): the cards open upright at that camera,
     * around it, centred on it along the edge and kept on the screen.
     */
    private void placeOpenCards() {
        if (!window.isUprightWhileOpen() || !view.openCardsSpan(cardSpan)) {
            return;
        }
        // the pills stay drawn at the camera while cards are open: the cards open past them, not over them
        float clear = Math.max(sideHoleR, view.pillThickness() / 2f);
        float[] offset = openCardsOffset(window.sideways(), sideHoleX, sideHoleY, clear, sideScreenW, sideScreenH,
                cardSpan, density * OPEN_CARD_MARGIN_DP);
        openOffsetX = offset[0];
        openOffsetY = offset[1];
        window.setOpenOffset(offset[0], offset[1]);
    }

    /**
     * How far the upright island moves so its cards ({@code span}: top, bottom, left, right) open right beside the camera
     * ({@code holeX}, {@code holeY}; {@code holeR} is how far the pills there reach from its centre) on its side, centred on its height, kept on the screen by
     * {@code margin}: the content never lies under the camera.
     */
    static float[] openCardsOffset(int edge, float holeX, float holeY, float holeR, int screenW, int screenH, float[] span,
                                   float margin) {
        float top = span[0], bottom = span[1], left = span[2], right = span[3];
        float dx = edge == IslandWindow.SIDE_RIGHT ? (holeX - holeR - margin) - right : (holeX + holeR + margin) - left;
        dx = Math.max(margin - left, Math.min(dx, screenW - margin - right));
        float dy = holeY - (top + bottom) / 2f;
        dy = Math.min(dy, screenH - margin - bottom); // not past the bottom
        dy = Math.max(dy, margin - top); // and the top wins for a stack taller than the screen
        return new float[] {dx, dy};
    }

    /** Where the island's centre is horizontally: the middle, a quarter in from either side, plus the user's shift. */
    private float pillCenterX(int width) {
        float base;
        switch (ModuleSettings.pillAnchor()) {
            case ModuleSettings.ANCHOR_LEFT:
                base = width * PILL_SIDE_FRACTION;
                break;
            case ModuleSettings.ANCHOR_RIGHT:
                base = width * (1.0f - PILL_SIDE_FRACTION);
                break;
            default:
                base = width / 2.0f;
                break;
        }
        return base + (ModuleSettings.pillXDp() * density);
    }

    /** The status bar's centre line plus the user's vertical shift. */
    private float pillCenterY() {
        return statusBarCenterY() + (ModuleSettings.pillYDp() * density);
    }

    private Rect cameraCutout() {
        DisplayCutout cutout = window.cutout();
        Rect top = cutout == null ? null : cutout.getBoundingRectTop();
        return top == null || top.isEmpty() ? null : top;
    }

    /** Vertical centre of the status bar contents (where the camera hole is), in screen pixels. */
    private float statusBarCenterY() {
        if (statusBarView != null) {
            int id = statusBarView.getResources().getIdentifier("status_bar_contents", "id", "com.android.systemui");
            View contents = id == 0 ? null : statusBarView.findViewById(id);
            if (contents != null && contents.getHeight() > 0 && contents.isAttachedToWindow()) {
                contents.getLocationOnScreen(screenPos);
                return screenPos[1] + contents.getHeight() / 2.0f;
            }
        }
        int resId = ctx.getResources().getIdentifier("status_bar_height", "dimen", "android");
        float barHeight = resId != 0 ? ctx.getResources().getDimension(resId) : FALLBACK_STATUS_BAR_HEIGHT_DP * density;
        return STATUS_BAR_CENTER_RATIO * barHeight;
    }

    void setNeededHeight(int px) {
        neededHeight = px;
        applyWindowHeight();
    }

    private void applyWindowHeight() {
        if (window == null) {
            return;
        }
        boolean sideways = window.turned();
        // the island at a side camera keeps its geometry while its cards are open upright
        float centreY = window.sideways() != IslandWindow.SIDE_NONE ? sidewaysCentreY : pillCenterY();
        int height = Math.max(neededHeight, Math.round(centreY + density * WINDOW_EXTRA_HEIGHT_DP));
        if (view != null && view.isExpanded()) {
            // turned, the island's height runs across the screen's long side
            Rect bounds = window.windowBounds();
            height = Math.max(height, sideways ? Math.max(bounds.width(), bounds.height()) : bounds.height());
        }
        window.setWindowHeight(height);
    }

    // ---- launcher exit animation ---------------------------------------------------------------

    void setOngoingActivityController(Object controller) {
        exit.setOngoingActivityController(controller);
        exitPackages = new LinkedHashSet<>();
    }

    /** Remembers the packages of the latest refresh and tells the launcher when they changed. */
    void updateExitPackages(Set<String> packages) {
        if (!packages.equals(exitPackages)) {
            exitPackages = packages;
            pushExitTargets(false);
        }
    }

    /** Tells the launcher where the island rests (portrait and landscape), see {@link ExitAnimationBridge}. */
    void pushExitTargets(boolean force) {
        if (!ready()) {
            return;
        }
        Rect bounds = window.windowBounds();
        int shortSide = Math.min(bounds.width(), bounds.height());
        int longSide = Math.max(bounds.width(), bounds.height());
        view.getRestingPillBounds(scratch);
        float pillWidth = Math.max(scratch.width(), density * MIN_EXIT_TARGET_WIDTH_DP);
        float pillHeight = Math.max(scratch.height(), density * MIN_EXIT_TARGET_HEIGHT_DP);
        float portraitY = centerYPortrait > 0.0f ? centerYPortrait : FALLBACK_CENTER_Y_PORTRAIT_DP * density;
        float landscapeY = centerYLandscape > 0.0f ? centerYLandscape : FALLBACK_CENTER_Y_LANDSCAPE_DP * density;
        exit.push(exitPackages, pillRect(shortSide, portraitY, pillWidth, pillHeight),
                pillRect(longSide, landscapeY, pillWidth, pillHeight), force);
    }

    private static Rect pillRect(float screenWidth, float centerY, float pillWidth, float pillHeight) {
        float halfW = pillWidth / 2.0f;
        float halfH = pillHeight / 2.0f;
        return new Rect(Math.round(screenWidth / 2.0f - halfW), Math.round(centerY - halfH),
                Math.round(screenWidth / 2.0f + halfW), Math.round(halfH + centerY));
    }

    // ---- per frame -----------------------------------------------------------------------------

    /** After every island frame: keeps the touch region, status-bar icon fading and audio capture in sync. */
    void onFrame() {
        try {
            syncFrame();
        } catch (Throwable t) {
            XLog.once("IslandController.onIslandFrame", t);
        }
    }

    private void syncFrame() {
        if (!ready()) {
            return;
        }
        if (window.isUprightWhileOpen() && !view.isExpanded() && !view.hasCards()) {
            // the last card has folded away: the pill goes back to the camera on the side
            window.setUprightWhileOpen(false);
            stopMotionAtCamera();
            applyWindowHeight();
        } else if (window.isUprightWhileOpen() && view.isExpanded()) {
            placeOpenCards(); // cards come and go, and grow: stay centred on the camera
        }
        window.invalidateTouchRegion();
        boolean hidden = view.isFullyHidden();
        if (sleeping && hidden) window.stopBackdropSampling();
        window.setShown(true);
        if (!view.shadePulled()) {
            view.getCoverageBounds(scratch);
            // turned at a camera on the side, the island is nowhere near the status bar icons
            boolean upright = !window.turned();
            fader.update(scratch, upright && !hidden && view.visibleAlpha() > 0.3f, upright && view.takesWholeStatusBar());
        }
        audio.setActive(view.needsAudio());
    }
}
