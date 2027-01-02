package com.feurstagram.extension;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * Every on/off setting, declared once: its preference key, its default, the page
 * it belongs to, and the words the settings show for it. The settings pages, the
 * permanent lock, the unlock timer and the blocks all read from here, so adding a
 * setting is one line in this list.
 *
 * <p>The order of a family is the order of its rows on screen.
 */
public enum Toggle {

    FEED("block_feed", Family.SURFACE, true, "Home feed"),
    EXPLORE("block_explore", Family.SURFACE, true, "Explore"),
    REELS("block_reels", Family.SURFACE, false, "Reels"),
    FRIENDS_LANE("block_friends_lane", Family.SURFACE, true, "Friends in Reels",
            "Hide the Friends tab and its avatars in the Reels header."),
    STORIES("block_stories", Family.SURFACE, false, "Stories"),
    INSTANTS("block_instants", Family.SURFACE, true, "Instants"),
    NOTES("block_notes", Family.SURFACE, true, "Notes"),
    SUGGESTED("block_suggested", Family.SURFACE, true, "Suggested accounts"),
    ADS("block_ads", Family.SURFACE, true, "Ads", "Block sponsored ads across Instagram."),
    COMMENTS("block_comments", Family.SURFACE, false, "Comments",
            "Hide comment buttons, counts and lists on posts, Reels and stories."),
    NOTIFICATIONS("block_notifications", Family.SURFACE, false, "Notifications button",
            "Hide the notifications (heart) button in the feed header."),
    THREADS("block_threads", Family.SURFACE, true, "Threads button",
            "Hide the Threads button at the top of your profile."),
    AI("block_ai", Family.SURFACE, true, "AI",
            "Hide Muse at the top of your profile, and Meta AI in Search and in the Messages search."),

    NAV_HOME("nav_show_home", Family.NAV, true, "Home",
            "Show this icon in the navigation bar. These settings open from the FeurStagram icon at the "
                    + "top of your profile, or by long-pressing the first icon."),
    NAV_SEARCH("nav_show_search", Family.NAV, true, "Search"),
    NAV_REELS("nav_show_reels", Family.NAV, false, "Reels"),
    NAV_CREATE("nav_show_create", Family.NAV, true, "Create"),
    NAV_DIRECT("nav_show_direct", Family.NAV, true, "Messages"),
    NAV_PROFILE("nav_show_profile", Family.NAV, true, "Profile"),

    QUOICOUVIEW("quoicouview_mode", Family.EXPERIMENTAL, false, "Quoicouview mode",
            "Messages become the main page, with stories on top. Home is turned off."),
    FOLLOWING_FEED("limit_following_feed", Family.FEED, false, "Following feed only",
            "Show only accounts you follow (needs the feed unblocked)."),

    FORCE_SDR("force_sdr", Family.DISPLAY, true, "Force dark (disable HDR)",
            "Keep blacks deep by stopping Instagram forcing HDR on the UI."),
    GRAYSCALE("grayscale", Family.DISPLAY, false, "Grayscale",
            "Show Instagram without colour: interface, photos and videos. Only on screen; what you save or "
                    + "share keeps its colours."),
    HIDE_POPUPS("hide_toasts", Family.DISPLAY, true, "Instagram popups",
            "Hide every Instagram popup, including “couldn’t refresh feed”."),

    TELEMETRY("block_telemetry", Family.PRIVACY, true, "Block telemetry",
            "Stop the usage analytics Instagram uploads in the background. Sign-in, security checks and "
                    + "messages are not affected. Stays reversible under the permanent lock."),
    EXTERNAL_LINKS("external_links", Family.PRIVACY, false, "Open links outside Instagram",
            "Open links in their own app or your default browser instead of Instagram's browser."),

    GHOST_DM_SEEN("ghost_dm_seen", Family.GHOST, false, "Hide DM read receipts",
            "People don't see when you read their messages. Chats you read stay unread here too."),
    GHOST_TYPING("ghost_typing", Family.GHOST, false, "Hide typing indicator",
            "People don't see “typing…” while you write to them."),
    GHOST_STORY_VIEWS("ghost_story_views", Family.GHOST, false, "Hide story views",
            "Watch stories without appearing in their viewers. Rings still turn grey for you."),

    AUTO_UPDATE("auto_update", Family.UPDATES, true, "Automatic update check",
            "Check GitHub for a new version on launch.");

    /** Which page a setting is on, and how the permanent lock treats it. */
    public enum Family { SURFACE, NAV, EXPERIMENTAL, FEED, DISPLAY, PRIVACY, GHOST, UPDATES }

    public final String key;
    public final Family family;
    /** The value while the user has not chosen one. */
    public final boolean defaultValue;
    public final String label;
    /** The line under the label on the settings page. */
    public final String support;

    Toggle(String key, Family family, boolean defaultValue, String label) {
        this(key, family, defaultValue, label, family == Family.NAV
                ? "Show this icon in the navigation bar." : "Hide this surface in Instagram.");
    }

    Toggle(String key, Family family, boolean defaultValue, String label, String support) {
        this.key = key;
        this.family = family;
        this.defaultValue = defaultValue;
        this.label = label;
        this.support = support;
    }

    private static final Map<String, Toggle> BY_KEY = new HashMap<>();
    static {
        for (Toggle toggle : values()) BY_KEY.put(toggle.key, toggle);
    }

    /** The setting stored under {@code key}, or null for a key that is not one. */
    public static Toggle of(String key) {
        return BY_KEY.get(key);
    }

    /** A family's settings, in display order. */
    public static List<Toggle> in(Family family) {
        List<Toggle> out = new ArrayList<>();
        for (Toggle toggle : values()) {
            if (toggle.family == family) out.add(toggle);
        }
        return out;
    }

    /** The stored value, or the default. */
    public boolean isOn() {
        return Config.getBlocked(key, defaultValue);
    }

    /**
     * Whether the permanent lock can freeze this setting: the content blocks, the
     * navigation icons (hiding one is how people cut off a surface they keep falling
     * back into, issue #93) and "Following feed only", which keeps the ranked feed
     * away (issue #150). Privacy and display choices stay reversible.
     */
    public boolean isLockable() {
        return family == Family.SURFACE || family == Family.NAV || family == Family.FEED;
    }

    /** Whether {@code value} leaves the surface hidden; an icon's setting says "shown". */
    public boolean hides(boolean value) {
        return (family == Family.NAV) != value;
    }
}
