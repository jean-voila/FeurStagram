package com.feurstagram.extension;

import android.content.Context;
import android.content.SharedPreferences;

import java.util.HashMap;

/**
 * Runtime configuration backed by SharedPreferences ("feurstagram_prefs").
 *
 * The on/off settings are declared in {@link Toggle}; this class stores them and
 * answers what applies right now: the stored value, the permanent "hardcore" lock,
 * the unlock timer and the modes that override a setting. The application Context
 * is resolved reflectively so no patched class needs to hand us one.
 */
public final class Config {

    private static final String PREFS = "feurstagram_prefs";

    /**
     * Set once any setting changes in this process. While true, leaving the
     * settings page forces a clean restart instead of returning to a stale UI.
     * Cleared implicitly on every process start.
     */
    private static boolean sNeedsRestart;

    /**
     * Snapshot of every block_* toggle captured when the settings page opens.
     * The permanent lock only freezes surfaces that were already blocked at this
     * snapshot, so a mis-toggle made during the current session can still be
     * undone until Done restarts the app. Null until captureBaseline() runs.
     */
    private static HashMap<String, Boolean> sBaseline;

    private Config() {}

    /** Resolve the process Application context via ActivityThread, or null. */
    public static Context getAppContext() {
        try {
            Class<?> activityThread = Class.forName("android.app.ActivityThread");
            Object app = activityThread.getMethod("currentApplication").invoke(null);
            return (Context) app;
        } catch (Throwable t) {
            return null;
        }
    }

    /** Kept once resolved: the hooks read settings for every request and feed item. */
    private static volatile SharedPreferences sPrefs;

    private static SharedPreferences prefs() {
        SharedPreferences known = sPrefs;
        if (known != null) return known;
        Context context = getAppContext();
        if (context == null) return null; // too early in the process: defaults apply
        SharedPreferences prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE);
        if (!sDefaultsSettled) settleDefaults(prefs);
        DebugBridge.applyArmed(context, prefs);
        sPrefs = prefs;
        return prefs;
    }

    /** Marks a preference file whose defaults have been settled (see settleDefaults). */
    private static final String DEFAULTS_KEY = "defaults_version";

    private static volatile boolean sDefaultsSettled;

    /**
     * New installations start with Reels content allowed and the Reels icon hidden
     * from the bottom bar ({@code block_reels} and {@code nav_show_reels} both default
     * to false). Installations from before kept {@code block_reels} implicit at
     * true, so it is written out for them once and their Reels stay blocked. An empty
     * preference file is a new installation; the marker key keeps this a one-off.
     */
    private static synchronized void settleDefaults(SharedPreferences prefs) {
        if (sDefaultsSettled) return;
        sDefaultsSettled = true;
        try {
            if (prefs.contains(DEFAULTS_KEY)) return;
            SharedPreferences.Editor edit = prefs.edit();
            if (!prefs.getAll().isEmpty() && !prefs.contains("block_reels")) {
                edit.putBoolean("block_reels", true);
            }
            edit.putInt(DEFAULTS_KEY, 2).apply();
        } catch (Throwable ignored) {
        }
    }

    public static boolean getBlocked(String key, boolean defaultValue) {
        SharedPreferences prefs = prefs();
        return prefs == null ? defaultValue : prefs.getBoolean(key, defaultValue);
    }

    /** A surface's stored block, with its default: what the settings show and save. */
    public static boolean storedBlocked(String key) {
        Toggle toggle = Toggle.of(key);
        return getBlocked(key, toggle == null || toggle.defaultValue);
    }

    /** What the app applies: the stored block, unless the unlock timer opens it now. */
    private static boolean effective(Toggle surface) {
        return surface.isOn() && !Timer.unlocks(surface.key);
    }

    static long getLong(String key, long def) {
        SharedPreferences prefs = prefs();
        try {
            return prefs == null ? def : prefs.getLong(key, def);
        } catch (ClassCastException e) {
            return def;
        }
    }

    static void putLong(String key, long value) {
        SharedPreferences prefs = prefs();
        if (prefs != null) prefs.edit().putLong(key, value).apply();
    }

    static String getString(String key, String def) {
        SharedPreferences prefs = prefs();
        try {
            return prefs == null ? def : prefs.getString(key, def);
        } catch (ClassCastException e) {
            return def;
        }
    }

    static void putString(String key, String value) {
        SharedPreferences prefs = prefs();
        if (prefs != null) prefs.edit().putString(key, value).apply();
    }

    /** A plain boolean write, outside the permanent lock's surface rules. */
    static void putBoolean(String key, boolean value) {
        SharedPreferences prefs = prefs();
        if (prefs != null) prefs.edit().putBoolean(key, value).apply();
    }

    public static void setBlocked(String key, boolean value) {
        // Hardcore lock only forbids *revealing* a surface. Hiding one is always
        // allowed so users can still tighten. A surface may be revealed only when
        // it was already visible at the start of the current settings session
        // (undo of a mis-toggle); one hidden at session open stays frozen until a
        // reinstall.
        if (isHardcoreMode()
                && isLockable(key)
                && !hidesSurface(key, value)
                && wasHiddenAtBaseline(key)) {
            return;
        }
        SharedPreferences prefs = prefs();
        if (prefs == null) return;
        prefs.edit().putBoolean(key, value).apply();
    }

    /** Whether the permanent lock can freeze this key ({@link Toggle#isLockable}). */
    public static boolean isLockable(String key) {
        Toggle toggle = Toggle.of(key);
        return toggle != null && toggle.isLockable();
    }

    /** Whether this value leaves the surface hidden ({@link Toggle#hides}). */
    public static boolean hidesSurface(String key, boolean value) {
        Toggle toggle = Toggle.of(key);
        return toggle != null && toggle.hides(value);
    }

    public static boolean isHardcoreMode() {
        return getBlocked("hardcore_mode", false);
    }

    public static void enableHardcoreMode() {
        SharedPreferences prefs = prefs();
        if (prefs == null) return;
        prefs.edit().putBoolean("hardcore_mode", true).apply();
    }

    /** Whether to check GitHub for a newer release on launch. On by default. */
    public static boolean isAutoUpdateEnabled() {
        return Toggle.AUTO_UPDATE.isOn();
    }

    /**
     * Whether Instagram's window is pinned to SDR (COLOR_MODE_DEFAULT) instead of
     * the HDR mode Instagram forces on some accounts. On by default: the HDR
     * window mode only lifts the black floor of the dark UI (washed-out fond) with
     * no visible benefit. Not a block_* surface, so the permanent lock ignores it.
     */
    public static boolean isForceSdr() { return Toggle.FORCE_SDR.isOn(); }

    /** Whether Instagram is drawn in grayscale ({@link Grayscale}). Off by default; not a surface. */
    public static boolean isGrayscale() { return Toggle.GRAYSCALE.isOn(); }

    /**
     * Whether the home feed is restricted to accounts you follow (chronological
     * "Following" feed) instead of the recommended feed. Off by default. The
     * permanent lock freezes it once it is on (see {@link #isLockable}).
     */
    public static boolean isFollowingFeedOnly() {
        return Toggle.FOLLOWING_FEED.isOn();
    }

    public static boolean isFeedBlocked()      { return effective(Toggle.FEED); }
    public static boolean isExploreBlocked()   { return effective(Toggle.EXPLORE); }
    public static boolean isReelsBlocked()     { return effective(Toggle.REELS); }
    /**
     * Whether the "Friends" tab and its avatar facepile are hidden from the Reels
     * viewer's header. On by default: Instagram gates that entry point behind a
     * server flag ({@code friends_lane_floating_pogs_entrypoint_enabled}) only
     * reachable from an internal developer menu, so the only way out is to drop
     * it from the view tree — issue #94.
     */
    public static boolean isFriendsLaneBlocked() { return effective(Toggle.FRIENDS_LANE); }
    public static boolean isStoriesBlocked()   { return effective(Toggle.STORIES); }
    public static boolean isInstantsBlocked()  { return effective(Toggle.INSTANTS); }
    public static boolean isNotesBlocked()     { return effective(Toggle.NOTES); }
    public static boolean isSuggestedBlocked() { return effective(Toggle.SUGGESTED); }
    public static boolean isAdsBlocked()       { return effective(Toggle.ADS); }
    /** Comment buttons, counts and lists ({@link Comments}). Off by default. */
    public static boolean isCommentsBlocked()  { return effective(Toggle.COMMENTS); }

    /**
     * Whether Instagram's analytics uploads are cancelled ({@link Block#onRequest}).
     * On by default, for new installs and for updates alike (the key was never
     * stored before). Not a surface: the permanent lock never freezes it, so it can
     * always be turned back off.
     */
    public static boolean isTelemetryBlocked() { return Toggle.TELEMETRY.isOn(); }

    /**
     * Whether the notifications ("heart") button in the feed header is hidden.
     * Off by default: it's an opt-in distraction cut, and people expect their
     * notifications entry-point to still be there after an update.
     */
    public static boolean isNotificationsButtonBlocked() { return effective(Toggle.NOTIFICATIONS); }

    /** Whether the Threads button in the profile header is hidden. On by default. */
    public static boolean isThreadsButtonBlocked() { return effective(Toggle.THREADS); }

    /** Whether Meta's AI is hidden ({@link MetaAi}). On by default. */
    public static boolean isAiBlocked() { return effective(Toggle.AI); }

    /**
     * Whether links open in the app registered for them, or the default browser,
     * instead of Instagram's in-app browser ({@link ExternalLinks}). Off by default.
     */
    public static boolean isExternalLinksEnabled() { return Toggle.EXTERNAL_LINKS.isOn(); }

    /**
     * Whether Instagram's popups (its own toasts: "Couldn't refresh feed",
     * "Impossible d'actualiser le fil", ...) are dropped. On by default: blocking
     * a surface makes Instagram see a failed request and raise one every time, so
     * they are noise the mod creates itself. All of them go, not just the errors —
     * see {@link Popups}. Deliberately not a {@code block_*} key: it is not a
     * content surface, so the permanent lock must not freeze it.
     */
    public static boolean arePopupsHidden() { return Toggle.HIDE_POPUPS.isOn(); }

    /**
     * Whether the Home icon is on the bar (issue #127). Long-pressing a tab is the
     * only way into the settings: with Home hidden the gesture moves to the first
     * icon left on the bar, so Home only goes once another icon is there to take
     * it over — hiding every icon keeps Home, or the settings would be unreachable.
     */
    public static boolean isHomeTabShown() {
        if (isQuoicouviewEnabled()) return false; // Messages, always shown, takes over
        // A running unlock session that opens the feed brings its icon back.
        if (Timer.unlocks("block_feed")) return true;
        if (Toggle.NAV_HOME.isOn()) return true;
        for (Toggle icon : Toggle.in(Toggle.Family.NAV)) {
            if (icon != Toggle.NAV_HOME && icon.isOn()) return false;
        }
        return true;
    }

    /**
     * Quoicouview mode (experimental, off by default): Messages is the main page,
     * with the stories tray on top of it, and Home is off. While it is on, Home
     * counts as hidden, Messages as shown and the landing page is Messages,
     * whatever their own settings say; those are kept and apply again once the
     * mode is turned off. Not a block_* surface, so the permanent lock does not
     * freeze it, but it cannot bring back a Messages icon the lock keeps hidden:
     * the mode simply does not apply then. See {@link Quoicouview}.
     */
    public static boolean isQuoicouviewEnabled() {
        return Toggle.QUOICOUVIEW.isOn() && isQuoicouviewAvailable();
    }

    /** False while the permanent lock keeps the Messages icon hidden. */
    public static boolean isQuoicouviewAvailable() {
        return !(isHardcoreMode() && !Toggle.NAV_DIRECT.isOn());
    }

    /** Whether the card presenting Quoicouview mode has been shown on this installation. */
    public static boolean isQuoicouviewIntroShown() { return getBlocked("quoicouview_intro_shown", false); }

    public static void setQuoicouviewIntroShown() { setBlocked("quoicouview_intro_shown", true); }

    /**
     * Whether the first-run coach mark (long-press Home to open settings) has
     * already been shown on this installation. Set once, never cleared: the guide
     * is a one-time thing, not a setting.
     */
    public static boolean isOnboardingDone() { return getBlocked("onboarding_done", false); }

    public static void setOnboardingDone() { setBlocked("onboarding_done", true); }

    /** Whether the bottom-bar icon for a {@code nav_show_*} key is currently shown. */
    public static boolean isNavTabShown(String navKey) {
        // A running unlock session also brings back the icon of what it opens.
        if ("nav_show_reels".equals(navKey) && Timer.unlocks("block_reels")) return true;
        if ("nav_show_search".equals(navKey) && Timer.unlocks("block_explore")) return true;
        if ("nav_show_home".equals(navKey)) return isHomeTabShown();
        if ("nav_show_direct".equals(navKey) && isQuoicouviewEnabled()) return true;
        return storedBlocked(navKey);
    }

    /** The {@code nav_show_*} key behind a bottom-bar tab's resource name, or null. */
    public static String navKeyForTab(String tab) {
        if (tab == null) return null;
        switch (tab) {
            case "feed_tab": return "nav_show_home";
            case "search_tab": return "nav_show_search";
            case "clips_tab": return "nav_show_reels";
            case "creation_tab": return "nav_show_create";
            case "direct_tab": return "nav_show_direct";
            case "profile_tab": return "nav_show_profile";
            default: return null;
        }
    }

    /**
     * The {@code nav_show_*} key whose icon a landing page rides on, or null for
     * anything unrecognised.
     */
    public static String navKeyForLanding(String landing) {
        if ("home".equals(landing)) return "nav_show_home";
        if ("search".equals(landing)) return "nav_show_search";
        if ("direct".equals(landing)) return "nav_show_direct";
        if ("profile".equals(landing)) return "nav_show_profile";
        return null;
    }

    /**
     * Whether a surface may be used as the landing page. Landing on a tab that was
     * hidden from the bottom bar would hand back the very surface the user removed —
     * and under the permanent lock it was a way around a frozen toggle, since the
     * landing picker was never locked (issue #116). So a hidden tab is not a
     * candidate, lock or no lock.
     */
    public static boolean isLandingAvailable(String landing) {
        if (isQuoicouviewEnabled()) return "direct".equals(landing);
        String navKey = navKeyForLanding(landing);
        return navKey == null || isNavTabShown(navKey);
    }

    /** Snapshot every lockable setting's current value for the permanent lock. */
    public static void captureBaseline() {
        HashMap<String, Boolean> baseline = new HashMap<>();
        for (Toggle toggle : Toggle.values()) {
            if (toggle.isLockable()) baseline.put(toggle.key, toggle.isOn());
        }
        sBaseline = baseline;
    }

    /**
     * True if the given key's surface was already hidden at the start of the
     * current settings session, or is now when none was started (a write from
     * outside the settings page).
     */
    public static boolean wasHiddenAtBaseline(String key) {
        Boolean captured = sBaseline == null ? null : sBaseline.get(key);
        return hidesSurface(key, captured != null ? captured : storedBlocked(key));
    }

    /**
     * The surface the app should jump to on cold start: one of "home" (default),
     * "search", "direct", "profile".
     */
    public static String getLandingPage() {
        if (isQuoicouviewEnabled()) return "direct";
        SharedPreferences prefs = prefs();
        String stored = prefs == null ? "home" : prefs.getString("landing_page", "home");
        // The stored choice is kept as-is so re-showing the tab restores it, but a
        // landing page whose tab is hidden right now falls back to "home": the home
        // feed, or with the Home icon hidden too, the first icon on the bar.
        return isLandingAvailable(stored) ? stored : "home";
    }

    public static void setLandingPage(String value) {
        if (!isLandingAvailable(value)) return;
        SharedPreferences prefs = prefs();
        if (prefs == null) return;
        prefs.edit().putString("landing_page", value).apply();
    }

    /**
     * The app version whose release notes have already been shown, or null on a
     * fresh install. Compared against the installed version on launch so the
     * "What's new" card appears exactly once after an update.
     */
    public static String getLastSeenVersion() {
        SharedPreferences prefs = prefs();
        return prefs == null ? null : prefs.getString("last_seen_version", null);
    }

    public static void setLastSeenVersion(String value) {
        SharedPreferences prefs = prefs();
        if (prefs == null || value == null) return;
        prefs.edit().putString("last_seen_version", value).apply();
    }

    /**
     * Tag of the newest release the last update check found ahead of the running
     * version ("v456-0-0-24-78"), or null when the check found nothing newer. Drives
     * the red dot on the settings tab between launches.
     */
    public static String getLatestKnownRelease() {
        SharedPreferences prefs = prefs();
        return prefs == null ? null : prefs.getString("latest_known_release", null);
    }

    public static void setLatestKnownRelease(String tag) {
        SharedPreferences prefs = prefs();
        if (prefs == null) return;
        if (tag == null) prefs.edit().remove("latest_known_release").apply();
        else prefs.edit().putString("latest_known_release", tag).apply();
    }

    /**
     * Tag of the release whose "Update available" page was closed without updating,
     * or null. From then on that release is announced by a smaller reminder card.
     */
    public static String getDismissedUpdate() {
        return getString("update_dismissed_tag", null);
    }

    public static void setDismissedUpdate(String tag) {
        putString("update_dismissed_tag", tag);
    }

    /** Launches since the dismissed release was last announced. */
    public static int getLaunchesSinceUpdateReminder() {
        SharedPreferences prefs = prefs();
        try {
            return prefs == null ? 0 : prefs.getInt("update_reminder_launches", 0);
        } catch (ClassCastException e) {
            return 0;
        }
    }

    public static void setLaunchesSinceUpdateReminder(int launches) {
        SharedPreferences prefs = prefs();
        if (prefs == null) return;
        prefs.edit().putInt("update_reminder_launches", launches).apply();
    }

    /**
     * Whether the page announcing the new official account has been closed with one
     * of its buttons. Until then it comes back on every launch.
     */
    public static boolean isNewAccountPageDone() {
        return getBlocked("new_account_page_done", false);
    }

    public static void setNewAccountPageDone() {
        SharedPreferences prefs = prefs();
        // Committed before the follow button opens the deep link, which may
        // immediately stop this activity.
        if (prefs != null) prefs.edit().putBoolean("new_account_page_done", true).commit();
    }

    public static void setNeedsRestart() { sNeedsRestart = true; }

    public static boolean isRestartPending() { return sNeedsRestart; }
}
