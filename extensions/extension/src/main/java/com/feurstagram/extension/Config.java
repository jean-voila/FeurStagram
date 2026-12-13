package com.feurstagram.extension;

import android.content.Context;
import android.content.SharedPreferences;

import java.util.HashMap;

/**
 * Runtime configuration backed by SharedPreferences ("feurstagram_prefs").
 *
 * Independent block toggles (feed, explore, reels, stories, instants, notes,
 * suggested, ads) plus the permanent "hardcore" lock. The application Context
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

    private static SharedPreferences prefs() {
        Context context = getAppContext();
        if (context == null) return null;
        SharedPreferences prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE);
        if (!sDefaultsSettled) settleDefaults(prefs);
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
        String def = SURFACE_DEFAULTS.get(key);
        return getBlocked(key, def == null || Boolean.parseBoolean(def));
    }

    /** What the app applies: the stored block, unless the unlock timer opens it now. */
    private static boolean effective(String key) {
        return storedBlocked(key) && !Timer.unlocks(key);
    }

    private static final java.util.Map<String, String> SURFACE_DEFAULTS = new java.util.HashMap<>();
    static {
        String[][] defaults = {
                {"block_feed", "true"},
                {"block_explore", "true"},
                {"block_reels", "false"},
                {"block_friends_lane", "true"},
                {"block_stories", "false"},
                {"block_instants", "true"},
                {"block_notes", "true"},
                {"block_suggested", "true"},
                {"block_ads", "true"},
                {"block_comments", "false"},
                {"block_notifications", "false"},
                {"block_threads", "true"},
                {"block_ai", "true"},
        };
        for (String[] entry : defaults) SURFACE_DEFAULTS.put(entry[0], entry[1]);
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

    /**
     * Toggles the permanent lock can freeze: the content blocks and the
     * navigation-bar icons. The nav icons are cosmetic, but hiding one is how
     * people cut off a surface they keep falling back into (the Direct tab's
     * search behaves like Explore), so leaving them freely re-enabled defeated
     * the lock — issue #93. "Following feed only" counts too: it is what keeps the
     * ranked feed away for people who keep the feed itself — issue #150.
     */
    public static boolean isLockable(String key) {
        if (key == null || UNLOCKED_KEYS.contains(key)) return false;
        return key.startsWith("block_") || key.startsWith("nav_show_")
                || "limit_following_feed".equals(key);
    }

    /**
     * block_* keys the permanent lock leaves alone: privacy choices, not
     * distractions, so they stay reversible.
     */
    private static final java.util.Set<String> UNLOCKED_KEYS = new java.util.HashSet<>(
            java.util.Arrays.asList("block_telemetry"));

    /**
     * Whether this value leaves the surface hidden. The two families store
     * opposite polarities: {@code block_*} (and {@code limit_following_feed}, which
     * hides the ranked feed) is true when hidden, {@code nav_show_*} is true when
     * shown.
     */
    public static boolean hidesSurface(String key, boolean value) {
        if (key == null) return false;
        return key.startsWith("nav_show_") ? !value : value;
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
        return getBlocked("auto_update", true);
    }

    /**
     * Whether Instagram's window is pinned to SDR (COLOR_MODE_DEFAULT) instead of
     * the HDR mode Instagram forces on some accounts. On by default: the HDR
     * window mode only lifts the black floor of the dark UI (washed-out fond) with
     * no visible benefit. Not a block_* surface, so the permanent lock ignores it.
     */
    public static boolean isForceSdr() { return getBlocked("force_sdr", true); }

    /** Whether Instagram is drawn in grayscale ({@link Grayscale}). Off by default; not a surface. */
    public static boolean isGrayscale() { return getBlocked("grayscale", false); }

    /**
     * Whether the home feed is restricted to accounts you follow (chronological
     * "Following" feed) instead of the recommended feed. Off by default. The
     * permanent lock freezes it once it is on (see {@link #isLockable}).
     */
    public static boolean isFollowingFeedOnly() {
        return getBlocked("limit_following_feed", false);
    }

    public static boolean isFeedBlocked()      { return effective("block_feed"); }
    public static boolean isExploreBlocked()   { return effective("block_explore"); }
    public static boolean isReelsBlocked()     { return effective("block_reels"); }
    /**
     * Whether the "Friends" tab and its avatar facepile are hidden from the Reels
     * viewer's header. On by default: Instagram gates that entry point behind a
     * server flag ({@code friends_lane_floating_pogs_entrypoint_enabled}) only
     * reachable from an internal developer menu, so the only way out is to drop
     * it from the view tree — issue #94.
     */
    public static boolean isFriendsLaneBlocked() { return effective("block_friends_lane"); }
    public static boolean isStoriesBlocked()   { return effective("block_stories"); }
    public static boolean isInstantsBlocked()  { return effective("block_instants"); }
    public static boolean isNotesBlocked()     { return effective("block_notes"); }
    public static boolean isSuggestedBlocked() { return effective("block_suggested"); }
    public static boolean isAdsBlocked()       { return effective("block_ads"); }
    /** Comment buttons, counts and lists ({@link Comments}). Off by default. */
    public static boolean isCommentsBlocked()  { return effective("block_comments"); }

    /**
     * Whether Instagram's analytics uploads are cancelled ({@link Block#onRequest}).
     * On by default, for new installs and for updates alike (the key was never
     * stored before). Not a surface: the permanent lock never freezes it, so it can
     * always be turned back off.
     */
    public static boolean isTelemetryBlocked() { return getBlocked("block_telemetry", true); }

    /**
     * Whether the notifications ("heart") button in the feed header is hidden.
     * Off by default: it's an opt-in distraction cut, and people expect their
     * notifications entry-point to still be there after an update.
     */
    public static boolean isNotificationsButtonBlocked() { return effective("block_notifications"); }

    /** Whether the Threads button in the profile header is hidden. On by default. */
    public static boolean isThreadsButtonBlocked() { return effective("block_threads"); }

    /**
     * Whether Meta's AI is hidden: the Muse button in the profile header, the AI
     * answer above search results, the "Ask Meta AI" section of the Messages search
     * with the Meta AI button of its bar, and Meta AI's mention in both search bars.
     * On by default.
     */
    public static boolean isAiBlocked() { return effective("block_ai"); }

    /**
     * Whether Instagram's popups (its own toasts: "Couldn't refresh feed",
     * "Impossible d'actualiser le fil", ...) are dropped. On by default: blocking
     * a surface makes Instagram see a failed request and raise one every time, so
     * they are noise the mod creates itself. All of them go, not just the errors —
     * see {@link Toasts}. Deliberately not a {@code block_*} key: it is not a
     * content surface, so the permanent lock must not freeze it.
     */
    public static boolean arePopupsHidden() { return getBlocked("hide_toasts", true); }

    /**
     * Bottom-navigation icon visibility, stored per tab as {@code nav_show_<tab>}
     * (true = shown). Independent of the content blocks, so hiding the Reels
     * *icon* is decoupled from blocking Reels *content*. Reels defaults to hidden
     * to preserve the previous behaviour (blocking reels used to also hide the tab).
     */
    public static boolean isReelsTabShown() { return getBlocked("nav_show_reels", false); }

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
        if (getBlocked("nav_show_home", true)) return true;
        for (String key : NAV_KEYS) {
            if (!"nav_show_home".equals(key) && getBlocked(key, navDefault(key))) return false;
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
        return getBlocked("quoicouview_mode", false) && isQuoicouviewAvailable();
    }

    /** False while the permanent lock keeps the Messages icon hidden. */
    public static boolean isQuoicouviewAvailable() {
        return !(isHardcoreMode() && !getBlocked("nav_show_direct", true));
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

    /** Navigation-bar icons, with the default the getters use (true = shown). */
    private static final String[] NAV_KEYS = {
            "nav_show_home", "nav_show_search", "nav_show_reels", "nav_show_create",
            "nav_show_direct", "nav_show_profile",
    };

    /** Only Reels defaults to hidden; see {@link #isReelsTabShown()}. */
    public static boolean navDefault(String key) {
        return !"nav_show_reels".equals(key);
    }

    /** Whether the bottom-bar icon for a {@code nav_show_*} key is currently shown. */
    public static boolean isNavTabShown(String navKey) {
        // A running unlock session also brings back the icon of what it opens.
        if ("nav_show_reels".equals(navKey) && Timer.unlocks("block_reels")) return true;
        if ("nav_show_search".equals(navKey) && Timer.unlocks("block_explore")) return true;
        if ("nav_show_home".equals(navKey)) return isHomeTabShown();
        if ("nav_show_direct".equals(navKey) && isQuoicouviewEnabled()) return true;
        return getBlocked(navKey, navDefault(navKey));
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

    /** Snapshot every lockable toggle's current value for the permanent lock. */
    public static void captureBaseline() {
        HashMap<String, Boolean> baseline = new HashMap<>();
        baseline.put("block_feed", storedBlocked("block_feed"));
        baseline.put("block_explore", storedBlocked("block_explore"));
        baseline.put("block_reels", storedBlocked("block_reels"));
        baseline.put("block_friends_lane", storedBlocked("block_friends_lane"));
        baseline.put("block_stories", storedBlocked("block_stories"));
        baseline.put("block_instants", storedBlocked("block_instants"));
        baseline.put("block_notes", storedBlocked("block_notes"));
        baseline.put("block_suggested", storedBlocked("block_suggested"));
        baseline.put("block_ads", storedBlocked("block_ads"));
        baseline.put("block_comments", storedBlocked("block_comments"));
        baseline.put("limit_following_feed", isFollowingFeedOnly());
        for (String key : NAV_KEYS) {
            baseline.put(key, getBlocked(key, navDefault(key)));
        }
        sBaseline = baseline;
    }

    /**
     * True if the given key's surface was already hidden at the start of the
     * current settings session. Falls back to the live persisted value when no
     * baseline was captured (calls outside the settings page).
     */
    public static boolean wasHiddenAtBaseline(String key) {
        Boolean captured = sBaseline == null ? null : sBaseline.get(key);
        boolean value = captured != null ? captured : getBlocked(key, lockableDefault(key));
        return hidesSurface(key, value);
    }

    /**
     * Default for a lockable key, used only when no baseline was captured (a write
     * from outside the settings page). block_* falls back to false — "not blocked
     * at baseline" — which errs on the permissive side rather than freezing a
     * surface the user never locked.
     */
    private static boolean lockableDefault(String key) {
        if (key == null) return false;
        if (key.startsWith("nav_show_")) return navDefault(key);
        return false;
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
