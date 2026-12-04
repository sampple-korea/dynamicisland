package dev.android.dynamicisland.island.source;

import android.app.Notification;
import android.content.Context;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import dev.android.dynamicisland.island.model.IslandItem;
import dev.android.dynamicisland.xposed.XLog;
import dev.android.dynamicisland.settings.ModuleSettings;
import dev.android.dynamicisland.xposed.Refl;
import java.util.Collection;
import java.util.List;
import java.util.Set;

/**
 * Turns Samsung One UI System UI's ongoing-activity data (the Now Bar / live notification model) into
 * {@link IslandItem} cards, and builds the in-call card from System UI's ongoing-call controller.
 *
 * <p>The data is read by reflection ({@link OaReader}), so every field name has to match the
 * framework exactly. The work is split by concern: {@link OaActivity} (what one data object says),
 * {@link OaCardBuilder} (data to item), {@link ProgressBinder}, {@link OaViews}, {@link IconLoader},
 * {@link ActionWords} and {@link CallCardBuilder}. Used by the island controller on the main thread only.
 */
public final class OaSource {
    /** Delay before refreshing after a speaker toggle, so the audio route has settled. */
    private static final long SPEAKER_REFRESH_DELAY_MS = 500;

    /** System UI's ongoing-call controller, set by the hooks once it exists. */
    public Object callController;
    /** Run on the main thread when the call card changed without a notification update (speaker route). */
    public Runnable onChanged;

    private final Handler main = new dev.android.dynamicisland.xposed.GuardedHandler(Looper.getMainLooper());
    private final OaReader reader;
    private final ProgressBinder progress;
    private final OaCardBuilder cards;
    private final CallCardBuilder calls;
    /**
     * Clock cards by notification key. The clock app turns its timer and stopwatch back into an ordinary notification
     * about a minute after it leaves the screen, and System UI then drops them from its live-activity lists; the card
     * stays while that notification is still up and still counting.
     */
    private final java.util.Map<String, HeldClock> heldClocks = new java.util.LinkedHashMap<>();
    private final ChronometerClock heldChronometers = new ChronometerClock();
    /** The posted notifications by key, from the last snapshot. */
    private volatile java.util.Map<String, android.service.notification.StatusBarNotification> posted =
            java.util.Collections.emptyMap();

    private static final class HeldClock {
        final IslandItem item;
        long when;
        /** Post time of the notification when its live activity was dropped; -1 while it is still live. */
        long droppedPost = -1L;
        boolean kept;

        HeldClock(IslandItem item, long when) {
            this.item = item;
            this.when = when;
        }
    }

    public OaSource(Context ctx, ClassLoader cl) {
        this(ctx, cl, new WhatsAppCallClock());
    }

    public OaSource(Context ctx, ClassLoader cl, WhatsAppCallClock callClock) {
        reader = new OaReader(cl);
        IconLoader icons = new IconLoader(ctx);
        progress = new ProgressBinder(icons);
        cards = new OaCardBuilder(icons, new OaViews(ctx), progress);
        calls = new CallCardBuilder(ctx, icons, reader, this::refreshSoon, callClock);
    }

    /** The notifications that are posted now; any thread. */
    public void notePosted(Collection<android.service.notification.StatusBarNotification> all) {
        java.util.Map<String, android.service.notification.StatusBarNotification> byKey = new java.util.HashMap<>();
        for (android.service.notification.StatusBarNotification sbn : all) {
            if (sbn != null) byKey.put(sbn.getKey(), sbn);
        }
        posted = byKey;
    }

    /** Package of the app on screen, or null when unknown. */
    public String foregroundPackage() {
        return reader.available() ? reader.foregroundPackage() : null;
    }

    /**
     * Samsung's non-media recorder activity is the recording signal, including paused recordings.
     * Read the raw store: foreground suppression must not turn a recording into a music player.
     * Playback activities from the same app keep their media flag and are left alone.
     */
    public boolean isVoiceRecording(String pkg, int userId) {
        if (!"com.sec.android.app.voicenote".equals(pkg) || userId < 0 || !reader.available()) {
            return false;
        }
        for (Object data : reader.allActivities()) {
            if (data == null) {
                continue;
            }
            OaActivity a = new OaActivity(data);
            int owner = a.sbn != null ? a.sbn.getUserId() : Refl.getInt(data, "mUserId", -1);
            if (pkg.equals(a.pkg) && owner == userId && a.key != null && !a.isMedia()
                    && !a.isGroupSummary() && !a.isDemoted()) {
                return true;
            }
        }
        return false;
    }

    /**
     * Adds a card per mirrored ongoing activity plus the call card. Packages that own an activity are
     * added to {@code packages}; keys of cards whose app is on screen go to {@code hiddenByForeground}.
     */
    public void collect(List<IslandItem> out, Set<String> hiddenByForeground, Collection<String> packages) {
        collect(out, hiddenByForeground, packages, foregroundPackage());
    }

    /** Shares the same foreground snapshot as the media and ordinary-notification sources. */
    public void collect(List<IslandItem> out, Set<String> hiddenByForeground, Collection<String> packages, String foreground) {
        collect(out, hiddenByForeground, packages, foreground, false);
    }

    /** {@code foregroundConfirmed}: the foreground package comes from a fresh task snapshot, not the vendor's cache. */
    public void collect(List<IslandItem> out, Set<String> hiddenByForeground, Collection<String> packages, String foreground,
            boolean foregroundConfirmed) {
        if (!reader.available()) {
            return;
        }
        Set<String> pip = reader.pipPackages();
        int order = 0;
        Set<String> seen = new java.util.HashSet<>();
        for (Object data : reader.activities()) {
            order = collectOne(data, order, out, foreground, pip, hiddenByForeground, packages, seen);
        }
        keepHeldClocks(out, foreground, pip, hiddenByForeground, packages, seen, order);
        calls.collect(callController, out, packages, hiddenByForeground, foreground, foregroundConfirmed);
    }

    /** Adds the card of one activity to {@code out}; returns the next sort order. */
    private int collectOne(Object data, int order, List<IslandItem> out, String foreground, Set<String> pip,
            Set<String> hiddenByForeground, Collection<String> packages, Set<String> seen) {
        if (data == null) {
            return order;
        }
        try {
            OaActivity a = new OaActivity(data);
            if (a.isMedia() || a.key == null || a.pkg == null) {
                return order;
            }
            if (a.isGroupSummary() || (a.isNowBarStyle() && !ModuleSettings.experimentalRecovery()) || a.isCallStyle() || a.isDemoted()) {
                return order;
            }
            String target = a.targetPackage();
            String appPkg = target != null ? target : a.pkg;
            packages.add(a.pkg);
            if (target != null) {
                packages.add(target);
            }
            // still live from here on: a demoted clock above falls through to the held card instead
            seen.add(a.key);
            if (pip.contains(appPkg) || pip.contains(a.pkg)) {
                return order;
            }
            if (foreground != null && (foreground.equals(appPkg) || foreground.equals(a.pkg))) {
                hiddenByForeground.add("oa:" + a.key);
                return order;
            }
            IslandItem item = cards.cardFor(a);
            item.postTime = Long.MAX_VALUE - order;
            out.add(item);
            holdIfClock(a, item);
            return order + 1;
        } catch (Throwable t) {
            XLog.e("OA item failed", t);
            return order + 1;
        }
    }

    /** Remembers a running clock card so it can outlive the live activity it came from. */
    private void holdIfClock(OaActivity a, IslandItem item) {
        if (item.kind == IslandItem.Kind.TIMER && item.hasChronometer() && a.notification != null) {
            heldClocks.put(a.key, new HeldClock(item, a.notification.when));
        } else {
            heldClocks.remove(a.key);
        }
    }

    /**
     * Shows the clock cards whose live activity System UI dropped while their notification is still posted, ongoing
     * and counting; a new start time in it moves the card's clock along (paused and resumed, or reset).
     */
    private void keepHeldClocks(List<IslandItem> out, String foreground, Set<String> pip, Set<String> hiddenByForeground,
            Collection<String> packages, Set<String> seen, int order) {
        java.util.Map<String, android.service.notification.StatusBarNotification> now = posted;
        java.util.Iterator<java.util.Map.Entry<String, HeldClock>> it = heldClocks.entrySet().iterator();
        while (it.hasNext()) {
            java.util.Map.Entry<String, HeldClock> entry = it.next();
            if (seen.contains(entry.getKey())) {
                continue;
            }
            HeldClock held = entry.getValue();
            android.service.notification.StatusBarNotification sbn = now.get(held.item.sourceKey != null ? held.item.sourceKey : entry.getKey());
            Notification n = sbn == null ? null : sbn.getNotification();
            String drop = sbn == null ? "not posted" : !stillCounting(n) ? "not counting"
                    : changedWithoutClock(held, sbn) ? "changed without a clock" : null;
            if (drop != null) {
                it.remove();
                if (held.kept || sbn != null) {
                    dev.android.dynamicisland.xposed.Diagnostics.event("clock card dropped (" + drop + ") " + entry.getKey()
                            + " " + clockFacts(n, entry.getKey()));
                }
                continue;
            }
            if (!held.kept) {
                held.kept = true;
                dev.android.dynamicisland.xposed.Diagnostics.event("clock card kept after its live activity ended " + entry.getKey()
                        + " " + clockFacts(n, entry.getKey()));
            }
            // a notification clock runs from "when": a new one is a new start (resumed or reset)
            if (n.when != held.when && n.when > 0 && n.extras.getBoolean(Notification.EXTRA_SHOW_CHRONOMETER, false)) {
                held.when = n.when;
                held.item.chronoBase = n.when;
                held.item.chronoUsesElapsedRealtime = false;
                held.item.chronoCountDown = n.extras.getBoolean(Notification.EXTRA_CHRONOMETER_COUNT_DOWN,
                        held.item.chronoCountDown);
                heldChronometers.bind(held.item);
            }
            String pkg = held.item.packageName;
            if (pkg != null) packages.add(pkg);
            if (pkg != null && pip.contains(pkg)) {
                continue;
            }
            if (foreground != null && foreground.equals(pkg)) {
                hiddenByForeground.add(held.item.key);
                continue;
            }
            held.item.postTime = Long.MAX_VALUE - order++;
            out.add(held.item);
        }
    }

    /** What the clock notification says about itself, for the diagnostics log. */
    private String clockFacts(Notification n, String key) {
        if (n == null) {
            return "[gone]";
        }
        boolean listed = reader.findByNotificationKey(key) != null;
        return "[showChronometer=" + (n.extras.containsKey(Notification.EXTRA_SHOW_CHRONOMETER)
                ? n.extras.getBoolean(Notification.EXTRA_SHOW_CHRONOMETER, false) : "absent")
                + " countDown=" + n.extras.getBoolean(Notification.EXTRA_CHRONOMETER_COUNT_DOWN, false)
                + " ongoing=" + ((n.flags & Notification.FLAG_ONGOING_EVENT) != 0)
                + " customView=" + (n.contentView != null || n.bigContentView != null)
                + " liveExtras=" + n.extras.containsKey("android.ongoingActivityNoti.style")
                + " stillListed=" + listed + "]";
    }

    /**
     * An ongoing notification that still shows a running clock; one that does not say either way (a custom layout)
     * counts while it is ongoing.
     */
    static boolean stillCounting(Notification n) {
        if (n == null || (n.flags & Notification.FLAG_ONGOING_EVENT) == 0 || n.extras == null) {
            return false;
        }
        return !n.extras.containsKey(Notification.EXTRA_SHOW_CHRONOMETER)
                || n.extras.getBoolean(Notification.EXTRA_SHOW_CHRONOMETER, false);
    }

    /** A notification that does not say whether its clock runs and changed since it was dropped (paused, say). */
    private static boolean changedWithoutClock(HeldClock held, android.service.notification.StatusBarNotification sbn) {
        if (sbn.getNotification().extras.containsKey(Notification.EXTRA_SHOW_CHRONOMETER)) {
            return false;
        }
        if (held.droppedPost < 0) {
            held.droppedPost = sbn.getPostTime();
            return false;
        }
        return sbn.getPostTime() != held.droppedPost;
    }

    /** Card for the shade's live notification with this key, or null when it is not a plain ongoing activity. */
    public IslandItem itemForKey(String notificationKey) {
        if (!reader.available() || notificationKey == null) {
            return null;
        }
        try {
            Object data = reader.findByNotificationKey(notificationKey);
            return data == null ? null : shadeCard(new OaActivity(data));
        } catch (Throwable t) {
            XLog.e("OA shade item failed", t);
            return null;
        }
    }

    private IslandItem shadeCard(OaActivity a) {
        if (a.isMedia() || a.pkg == null || (a.isNowBarStyle() && !ModuleSettings.experimentalRecovery())) {
            return null;
        }
        // System UI no longer promotes it (the live activity ended): it is an ordinary notification again, and its own
        // row has to show, not a card made from what is left of the activity
        if (a.isDemoted()) {
            return null;
        }
        Notification n = a.notification;
        boolean handledElsewhere = n != null && (a.isGroupSummary() || a.isCallStyle()
                || n.extras.containsKey("android.mediaSession"));
        if (handledElsewhere || OaCardBuilder.kindOf(n, a.pkg) == IslandItem.Kind.CALL) {
            return null;
        }
        IslandItem card = cards.cardFor(a);
        return hasNothingToShow(card) ? null : card; // an empty card would hide the row's own content behind a blank pill
    }

    /** A card with no text, no custom view, no progress, no buttons and no pictures to put on it. */
    static boolean hasNothingToShow(IslandItem it) {
        return it == null || (it.remoteView == null && isBlank(it.title) && isBlank(it.subtitle) && isBlank(it.trailingText)
                && it.progress < 0.0f && !it.progressIndeterminate && it.actions.isEmpty() && !it.hasTeams()
                && it.leftImage == null && it.rightImage == null && it.cardImage == null);
    }

    private static boolean isBlank(CharSequence text) {
        return text == null || text.toString().trim().isEmpty();
    }

    /** Fills the segments, milestones and progress of an Android 16 ProgressStyle notification. */
    void bindProgressStyle(IslandItem it, Bundle extras, String pkg) {
        progress.bindStyle(it, extras, pkg);
    }

    private void refreshSoon() {
        if (onChanged != null) {
            main.postDelayed(onChanged, SPEAKER_REFRESH_DELAY_MS);
        }
    }

    /** True when the button title marks it as ending or cancelling something. */
    static boolean isDestructive(CharSequence title) {
        return ActionWords.isDestructive(title);
    }

    static boolean isSpeakerTitle(CharSequence title) {
        return ActionWords.isSpeaker(title);
    }

    static boolean isMuteTitle(CharSequence title) {
        return ActionWords.isMute(title);
    }
}
