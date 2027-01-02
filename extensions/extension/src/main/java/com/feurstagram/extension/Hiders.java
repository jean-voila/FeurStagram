package com.feurstagram.extension;

import android.app.Activity;
import android.content.Context;
import android.content.Intent;
import android.view.View;
import android.view.ViewGroup;
import android.view.ViewTreeObserver;
import android.widget.HorizontalScrollView;

import java.lang.reflect.Field;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Set;
import java.util.WeakHashMap;
import java.util.function.Predicate;

/**
 * What is hidden in Instagram's own views, and the landing-page redirect. Targets
 * are looked up by resource name ({@link Ids}) on every layout pass
 * ({@link LayoutPasses}), since Instagram rebuilds its views at will.
 */
public final class Hiders {

    private Hiders() {}

    /** The fully Compose inbox bypasses list-adapter hooks and cannot host the native stories view. */
    public static boolean useComposeInbox(boolean nativeChoice) {
        return nativeChoice && !Config.isQuoicouviewEnabled() && !Config.isNotesBlocked();
    }

    /** Hide what the settings hide on every layout pass of {@code root}'s window. */
    static void addSteps(LayoutPasses passes, ViewGroup root) {
        // Notes tray (also taken out of the inbox's list, see onListUpdate), Instants entry-points.
        hide(passes, root, "notes tray", Config::isNotesBlocked, null, "cf_hub_recycler_view");
        hide(passes, root, "instants", Config::isInstantsBlocked, null,
                "creation_entrypoint", "direct_quick_snap_consumption_preview");
        // Notifications ("heart") button in the feed header. Scoped to the header's
        // right button container: "notification" is also the unread-DM badge of the
        // Direct tab, and "news_tab" (its id since 458) a tab of large screens' rail.
        hide(passes, root, "notifications button", Config::isNotificationsButtonBlocked,
                "action_bar_buttons_container_right", NOTIFICATION_BUTTONS);
        hide(passes, root, "notifications tab", Config::isNotificationsButtonBlocked, "ls_nav_bar", "news_tab");
        // Buttons of the profile header with no id of their own, told by their
        // accessibility label: brand names, which Instagram leaves untranslated
        // ("Voir le profil sur Threads", "Muse").
        passes.then("Threads button", new Hider(Config::isThreadsButtonBlocked,
                () -> profileButtons(root, label -> label.contains("Threads"))));
        passes.then("Muse button", new Hider(Config::isAiBlocked,
                () -> profileButtons(root, label -> label.trim().equals("Muse"))));
        // Bottom-navigation icons. Home has its own rule: it carries the settings
        // gesture, so it may only go when another icon stays to take it over.
        passes.then("Home icon", new Hider(() -> {
            ViewGroup bar = tabBar(root);
            return bar != null && isHomeHidden(bar);
        }, () -> named(tabBar(root), "feed_tab")));
        for (String tab : new String[] {"search_tab", "clips_tab", "creation_tab", "direct_tab", "profile_tab"}) {
            // Through Config, which knows the icons a mode or a session forces.
            hide(passes, root, tab, () -> !Config.isNavTabShown(Config.navKeyForTab(tab)), null, tab);
        }
        // "Friends" tab in the Reels viewer header.
        passes.then("Friends in Reels", new Hider(Config::isFriendsLaneBlocked, () -> friendsLanes(root)));
    }

    /** The feed header's notifications button: its id since Instagram 458, then before. */
    static final String[] NOTIFICATION_BUTTONS = {"news_tab", "notification"};

    private interface Condition {
        boolean holds();
    }

    private interface Targets {
        List<View> find();
    }

    /**
     * Hide named views while {@code hidden} holds.
     *
     * @param scope a container's name to search within, for a view name used
     *              elsewhere too, or null for the whole window: some targets (the
     *              Instants "+", the Notes tray) are siblings of the tab bar
     */
    private static void hide(LayoutPasses passes, ViewGroup root, String what, Condition hidden,
                             String scope, String... names) {
        passes.then(what, new Hider(hidden, () -> {
            View window = root.getRootView();
            return named(scope == null ? window : Ids.find(window, scope), names);
        }));
    }

    private static List<View> named(View parent, String... names) {
        List<View> out = new ArrayList<>();
        for (String name : names) {
            View view = Ids.find(parent, name);
            if (view != null) out.add(view);
        }
        return out;
    }

    /**
     * Keeps views gone while a condition holds, and shows them again once it does
     * not. Only views hidden here are shown again: one Instagram hid itself is not
     * ours to bring back.
     */
    private static final class Hider implements LayoutPasses.Step {
        private final Condition hidden;
        private final Targets targets;
        private final Set<View> ours = Collections.newSetFromMap(new WeakHashMap<View, Boolean>());

        Hider(Condition hidden, Targets targets) {
            this.hidden = hidden;
            this.targets = targets;
        }

        @Override
        public void run() {
            if (!hidden.holds()) {
                if (ours.isEmpty()) return;
                for (View view : ours) view.setVisibility(View.VISIBLE);
                ours.clear();
                return;
            }
            for (View view : targets.find()) {
                if (view.getVisibility() == View.GONE) continue;
                view.setVisibility(View.GONE);
                ours.add(view);
            }
        }
    }

    /**
     * Called by Instagram's Back handling with the depth of its tab history (the
     * tabs Back walks back through, oldest first): the depth to act on.
     *
     * With the Home icon hidden (the toggle, or Quoicouview mode) the history
     * still starts on Home, where Instagram always starts, and Back from the
     * first tab shown would walk back onto the hidden feed. A hidden Home is not
     * counted, so Back from that tab leaves the app, as Back from Home does.
     * Instagram's own start is left alone: starting elsewhere changes how it
     * presents stories opened from Messages.
     */
    public static int backHistoryDepth(List<?> history, int depth) {
        try {
            if (history == null || Config.isHomeTabShown()) return depth;
            int shown = 0;
            for (Object entry : history) {
                if (!"fragment_feed".equals(fragmentTag(tabOf(entry)))) shown++;
            }
            return Math.min(depth, shown);
        } catch (Throwable t) {
            Failures.report("back history", t);
            return depth;
        }
    }

    /** The tab enum constant a tab-history entry holds, or null. */
    private static Object tabOf(Object entry) {
        if (entry == null) return null;
        for (Field field : entry.getClass().getDeclaredFields()) {
            if (!field.getType().isEnum() || java.lang.reflect.Modifier.isStatic(field.getModifiers())) continue;
            try {
                field.setAccessible(true);
                return field.get(entry);
            } catch (Throwable ignored) {
                // next field
            }
        }
        return null;
    }

    /** The "fragment_..." tag a tab enum constant carries, or null. */
    private static String fragmentTag(Object tab) {
        if (tab == null) return null;
        for (Class<?> c = tab.getClass(); c != null && c != Enum.class; c = c.getSuperclass()) {
            for (Field field : c.getDeclaredFields()) {
                if (field.getType() != String.class
                        || java.lang.reflect.Modifier.isStatic(field.getModifiers())) {
                    continue;
                }
                try {
                    field.setAccessible(true);
                    Object value = field.get(tab);
                    if (value instanceof String && ((String) value).startsWith("fragment_")) {
                        return (String) value;
                    }
                } catch (Throwable ignored) {
                    // next field
                }
            }
        }
        return null;
    }

    /**
     * The bar holding the tabs in the window of {@code view}, or null if it is not
     * laid out: the bottom bar, or on large screens (tablets, unfolded phones) the
     * side rail, where the bottom bar stays in the layout, empty (issue #160).
     */
    static ViewGroup tabBar(View view) {
        if (view == null) return null;
        View window = view.getRootView();
        ViewGroup bottom = Ids.findGroup(window, "tab_bar");
        if (bottom != null && bottom.getChildCount() > 0) return bottom;
        ViewGroup rail = Ids.findGroup(window, "ls_nav_bar");
        return rail != null && rail.getChildCount() > 0 ? rail : bottom;
    }

    /**
     * Whether a row of a list is the Notes tray. The tray's list model is
     * obfuscated, so the Notes tray patch rewrites this body with a check for it.
     */
    static boolean isNotesRow(Object row) {
        return false;
    }

    /**
     * Called with every list update an {@code IgRecyclerViewAdapter} applies: takes
     * the Notes tray out when Notes are blocked. Instagram draws that row either
     * around {@code cf_hub_recycler_view} or, on some accounts, with Compose and no
     * resource id at all, so the row itself goes rather than a view (issue #144).
     */
    public static void onListUpdate(Object update) {
        if (Config.isNotesBlocked()) removeRows(update, Hiders::isNotesRow);
    }

    /** Take the rows {@code unwanted} matches out of a list update. */
    static void removeRows(Object update, Predicate<Object> unwanted) {
        try {
            Field field = update == null ? null : Quoicouview.updateList(update);
            if (field == null) return;
            List<?> rows = (List<?>) field.get(update);
            if (rows == null) return;
            List<Object> kept = new ArrayList<>(rows.size());
            for (Object row : rows) {
                if (!unwanted.test(row)) kept.add(row);
            }
            if (kept.size() != rows.size()) field.set(update, kept);
        } catch (Throwable t) {
            Failures.report("hidden rows", t); // the list goes through as Instagram built it
        }
    }

    /** A tab's resource name ("feed_tab", "direct_tab", ...), or null. */
    static String tabName(View tab) {
        int id = tab.getId();
        if (id == View.NO_ID) return null;
        try {
            return tab.getResources().getResourceEntryName(id);
        } catch (Throwable ignored) {
            return null;
        }
    }

    /**
     * Whether Home is off the bar: the user hid it and another icon of this bar
     * is still shown to carry the settings gesture (see {@link Config#isHomeTabShown}).
     * The bar is checked too because Instagram drops tabs between versions, so a
     * tab the preferences call shown may not exist here.
     */
    static boolean isHomeHidden(ViewGroup bar) {
        if (Config.isHomeTabShown()) return false;
        for (int i = 0; i < bar.getChildCount(); i++) {
            String name = tabName(bar.getChildAt(i));
            String key = Config.navKeyForTab(name);
            if (key != null && !"feed_tab".equals(name) && Config.isNavTabShown(key)) return true;
        }
        return false;
    }

    private static boolean commentHiderInstalled;

    /**
     * The story viewer's comment (bubble) button is bound by a component that
     * keeps no flag of its own: while comments are blocked it is taken off the
     * screen on every layout pass of any window that has one.
     */
    static void installCommentButtonHider() {
        if (commentHiderInstalled || !Comments.hidden()) return;
        commentHiderInstalled = true;
        Windows.add(root -> root.getViewTreeObserver().addOnGlobalLayoutListener(() -> hideCommentButtons(root)));
    }

    /**
     * Comment controls with no flag of their own: the story viewer's comment
     * (bubble) button, and the "Add a comment…" bar under a reel opened on its own
     * (with its row, which only holds that bar and a camera shortcut).
     */
    private static void hideCommentButtons(View root) {
        try {
            hide(Ids.find(root, "reel_viewer_comments_button"));
            View composer = Ids.find(root, "comment_composer_inner_layout");
            if (composer != null && composer.getParent() instanceof ViewGroup
                    && ((ViewGroup) composer.getParent()).getChildCount() == 1) {
                hide((View) composer.getParent());
            } else {
                hide(composer);
            }
        } catch (Throwable t) {
            Failures.report("comment buttons", t);
        }
    }

    private static void hide(View view) {
        if (view != null && view.getVisibility() != View.GONE) view.setVisibility(View.GONE);
    }

    /**
     * The tab whose long-press opens the settings: Home while it is on the bar,
     * otherwise Messages in Quoicouview mode and the first icon still shown out of
     * it. Null until the bar is laid out.
     */
    static View settingsTab(View anyView) {
        ViewGroup bar = tabBar(anyView);
        if (bar == null) return null;
        // Messages is the main page there, wherever the layout puts its icon.
        if (Config.isQuoicouviewEnabled()) {
            for (int i = 0; i < bar.getChildCount(); i++) {
                View tab = bar.getChildAt(i);
                if ("direct_tab".equals(tabName(tab))) return tab;
            }
        }
        View home = null;
        for (int i = 0; i < bar.getChildCount(); i++) {
            View tab = bar.getChildAt(i);
            if ("feed_tab".equals(tabName(tab))) home = tab;
        }
        if (home != null && !isHomeHidden(bar)) return home;
        for (int i = 0; i < bar.getChildCount(); i++) {
            View tab = bar.getChildAt(i);
            String name = tabName(tab);
            String key = Config.navKeyForTab(name);
            if (key != null && !"feed_tab".equals(name) && Config.isNavTabShown(key)) return tab;
        }
        return home;
    }

    /** The buttons of the profile header's right-hand group whose label matches. */
    private static List<View> profileButtons(View root, Predicate<String> label) {
        List<View> out = new ArrayList<>();
        ViewGroup buttons = Ids.findGroup(root.getRootView(), "right_action_bar_buttons");
        for (int i = 0; buttons != null && i < buttons.getChildCount(); i++) {
            CharSequence description = buttons.getChildAt(i).getContentDescription();
            if (description != null && label.test(description.toString())) out.add(buttons.getChildAt(i));
        }
        return out;
    }

    /**
     * The "Friends" tab of the Reels viewer's header: a label plus a facepile of
     * avatars next to "Reels". Instagram only gates it on a server flag
     * ({@code friends_lane_floating_pogs_entrypoint_enabled}), so the entry point is
     * taken off the screen instead.
     *
     * The tabs carry no id, so they are addressed by position:
     * {@code clips_viewer_action_bar} holds {@code action_bar_tab_layout}, a
     * horizontal scroller wrapping a single row with one child per tab, Reels
     * first. Everything past it goes, so a second lane would too. The search is
     * scoped to the clips action bar because {@code action_bar_tab_layout} is reused
     * by other tabbed surfaces.
     */
    private static List<View> friendsLanes(View root) {
        List<View> out = new ArrayList<>();
        View bar = Ids.find(root.getRootView(), "clips_viewer_action_bar");
        ViewGroup strip = Ids.findGroup(bar, "action_bar_tab_layout");
        if (strip == null) return out; // not on the Reels surface right now
        if (strip instanceof HorizontalScrollView && strip.getChildCount() == 1
                && strip.getChildAt(0) instanceof ViewGroup) {
            strip = (ViewGroup) strip.getChildAt(0);
        }
        for (int i = 1; i < strip.getChildCount(); i++) out.add(strip.getChildAt(i));
        return out;
    }

    /**
     * Redirects to the chosen landing surface (search/direct/profile) once per
     * tab-bar build, then detaches. "home" needs no redirect, unless the Home icon
     * is hidden: the app would open on a page that is off the bar, so it moves on
     * to the first tab that is shown.
     */
    static final class LandingWatcher implements ViewTreeObserver.OnGlobalLayoutListener {
        private static final int MAX_ATTEMPTS = 30;
        private ViewGroup container;
        private boolean done;
        private int attempts;

        LandingWatcher(ViewGroup container) {
            this.container = container;
        }

        @Override
        public void onGlobalLayout() {
            ViewGroup root = container;
            if (root == null) return;
            if (done) {
                detach();
                return;
            }

            Context context = root.getContext();
            if (context == null) return;
            if (opensSomething(Activities.forView(root))) {
                detach(); // moving on would cover the page just opened (issue #212)
                return;
            }

            String landing = Config.getLandingPage();
            String target;
            if ("search".equals(landing)) {
                target = "search_tab";
            } else if ("direct".equals(landing)) {
                target = "direct_tab";
            } else if ("profile".equals(landing)) {
                target = "profile_tab";
            } else if (Config.isHomeTabShown()) {
                detach(); // "home" or unknown: nothing to do
                return;
            } else {
                target = null; // Home is hidden: the first tab still shown
            }

            View view;
            if (target == null) {
                ViewGroup bar = tabBar(root);
                if (bar == null) {
                    if (++attempts >= MAX_ATTEMPTS) detach();
                    return; // not laid out yet; retry up to the bound
                }
                if (!isHomeHidden(bar)) {
                    detach(); // Home kept: no other tab of this bar is shown
                    return;
                }
                view = firstLandableTab(bar);
                if (view == null) {
                    detach();
                    return;
                }
            } else {
                if (Ids.of(context, target) == 0) {
                    detach(); // not present in this build
                    return;
                }
                // Search the whole window so action-bar entries are reachable too.
                view = Ids.find(root.getRootView(), target);
            }
            if (view == null) {
                if (++attempts >= MAX_ATTEMPTS) detach();
                return; // not laid out yet; retry up to the bound
            }

            view.performClick();
            done = true;
            detach();
        }

        /**
         * Whether the app was started to show something: a notification, a link or a
         * share, as opposed to its icon (or FeurStagram's own restart).
         */
        private static boolean opensSomething(Activity activity) {
            Intent intent = activity == null ? null : activity.getIntent();
            String action = intent == null ? null : intent.getAction();
            return intent != null && (intent.getData() != null
                    || (action != null && !Intent.ACTION_MAIN.equals(action)));
        }

        /** First tab shown on the bar that opens a page (Home and Create excluded). */
        private View firstLandableTab(ViewGroup bar) {
            for (int i = 0; i < bar.getChildCount(); i++) {
                View tab = bar.getChildAt(i);
                String name = tabName(tab);
                if ("feed_tab".equals(name) || "creation_tab".equals(name)) continue;
                String key = Config.navKeyForTab(name);
                if (key != null && Config.isNavTabShown(key)) return tab;
            }
            return null;
        }

        private void detach() {
            ViewGroup root = container;
            if (root != null) {
                root.getViewTreeObserver().removeOnGlobalLayoutListener(this);
                container = null;
            }
        }
    }
}
