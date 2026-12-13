package com.feurstagram.extension;

import android.content.Context;
import android.content.res.Resources;
import android.view.View;
import android.view.ViewGroup;
import android.view.ViewTreeObserver;
import android.widget.HorizontalScrollView;

/**
 * UI-level hiders and the landing-page redirect, all installed on the main
 * tab bar. Each is a persistent global-layout listener that resolves its
 * target by resource name (with a clone fallback) so it survives Instagram
 * version bumps that reshuffle hex resource ids.
 */
public final class Hiders {

    private Hiders() {}

    /** The fully Compose inbox bypasses list-adapter hooks and cannot host the native stories view. */
    public static boolean useComposeInbox(boolean nativeChoice) {
        return nativeChoice && !Config.isQuoicouviewEnabled() && !Config.isNotesBlocked();
    }

    /** Install every UI hider and the landing redirect on the tab-bar root. */
    public static void installAll(ViewGroup root) {
        if (root == null) return;
        ViewTreeObserver observer = root.getViewTreeObserver();
        // Notes tray (also taken out of the inbox's list, see onListUpdate), Instants entry-points.
        observer.addOnGlobalLayoutListener(new VisibilityHider(root, "block_notes", "cf_hub_recycler_view"));
        observer.addOnGlobalLayoutListener(new VisibilityHider(root, "block_instants",
                "creation_entrypoint", "direct_quick_snap_consumption_preview"));
        // Notifications ("heart") button in the feed header. Opt-in (default visible).
        // Scoped to the feed action bar's right button container: the target view id
        // ("notification") is shared with the unread-DM badge on the Direct tab, so
        // an unscoped search could hide that badge instead.
        observer.addOnGlobalLayoutListener(new VisibilityHider(root, "block_notifications",
                false, false, "action_bar_buttons_container_right", "notification"));
        // On large screens that button is a tab of the side rail.
        observer.addOnGlobalLayoutListener(new VisibilityHider(root, "block_notifications",
                false, false, "ls_nav_bar", "news_tab"));
        // Threads and Muse (Meta's AI agent) buttons in the profile header.
        observer.addOnGlobalLayoutListener(new ProfileButtonHider(root,
                Config::isThreadsButtonBlocked, label -> label.contains("Threads")));
        observer.addOnGlobalLayoutListener(new ProfileButtonHider(root,
                Config::isAiBlocked, label -> label.trim().equals("Muse")));
        // Meta AI's answer at the top of the search results: see onAiListUpdate.
        // Its mention in the search box's hint.
        observer.addOnGlobalLayoutListener(new SearchHintFixer(root));
        // Bottom-navigation icons, each shown/hidden independently. These use the
        // inverted "nav_show_<tab>" preference (true = shown). Home has its own
        // hider: it carries the settings gesture, so it may only go when another
        // icon stays to take it over. Reels defaults to hidden, matching the old
        // "blocking reels hid its tab" behaviour.
        observer.addOnGlobalLayoutListener(new HomeTabHider(root));
        observer.addOnGlobalLayoutListener(new VisibilityHider(root, "nav_show_search", true, true, null, "search_tab"));
        observer.addOnGlobalLayoutListener(new VisibilityHider(root, "nav_show_reels", false, true, null, "clips_tab"));
        observer.addOnGlobalLayoutListener(new VisibilityHider(root, "nav_show_create", true, true, null, "creation_tab"));
        observer.addOnGlobalLayoutListener(new VisibilityHider(root, "nav_show_direct", true, true, null, "direct_tab"));
        observer.addOnGlobalLayoutListener(new VisibilityHider(root, "nav_show_profile", true, true, null, "profile_tab"));
        // "Friends" tab in the Reels viewer header.
        observer.addOnGlobalLayoutListener(new FriendsLaneHider(root));
        // Cold-start landing-page redirect.
        observer.addOnGlobalLayoutListener(new LandingWatcher(root));
        // Keep swipes off the pages whose tab was hidden.
        HiddenTabSwipeSkipper.install(root);
        // Stories tray on top of Messages, when Quoicouview mode is on.
        Quoicouview.install(root);
    }

    static int resolveId(Context context, String name) {
        Resources resources = context.getResources();
        int id = resources.getIdentifier(name, "id", context.getPackageName());
        if (id == 0) {
            id = resources.getIdentifier(name, "id", "com.instagram.android");
        }
        return id;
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
    public static int backHistoryDepth(java.util.List<?> history, int depth) {
        try {
            if (history == null || Config.isHomeTabShown()) return depth;
            int shown = 0;
            for (Object entry : history) {
                if (!"fragment_feed".equals(fragmentTag(tabOf(entry)))) shown++;
            }
            return Math.min(depth, shown);
        } catch (Throwable ignored) {
            return depth;
        }
    }

    /** The tab enum constant a tab-history entry holds, or null. */
    private static Object tabOf(Object entry) {
        if (entry == null) return null;
        for (java.lang.reflect.Field field : entry.getClass().getDeclaredFields()) {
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
            for (java.lang.reflect.Field field : c.getDeclaredFields()) {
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
        Context context = view.getContext();
        View window = view.getRootView();
        if (context == null || window == null) return null;
        ViewGroup bottom = barById(window, context, "tab_bar");
        if (bottom != null && bottom.getChildCount() > 0) return bottom;
        ViewGroup rail = barById(window, context, "ls_nav_bar");
        return rail != null && rail.getChildCount() > 0 ? rail : bottom;
    }

    private static ViewGroup barById(View window, Context context, String name) {
        int id = resolveId(context, name);
        View bar = id == 0 ? null : window.findViewById(id);
        return bar instanceof ViewGroup ? (ViewGroup) bar : null;
    }

    /**
     * Whether a row of a list is the Notes tray. The tray's list model is
     * obfuscated, so the Notes tray patch rewrites this body with a check for it.
     */
    static boolean isNotesRow(Object row) {
        return false;
    }

    /**
     * Whether a row of a list is Meta AI's answer above the search results. Its
     * list model is obfuscated, so the Meta AI patch rewrites this body with a
     * check for it.
     */
    static boolean isAiAnswerRow(Object row) {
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

    /**
     * Called with every list update an {@code IgRecyclerViewAdapter} applies:
     * takes Meta AI's answer out of the search results, so the list never makes
     * room for it.
     */
    public static void onAiListUpdate(Object update) {
        if (Config.isAiBlocked()) removeRows(update, Hiders::isAiAnswerRow);
    }

    /**
     * Called with the results of a Messages search before they are sorted into
     * sections: without Meta AI's answer and prompts, the "Ask Meta AI" section,
     * which only shows when it has rows, is left out.
     */
    public static java.util.List<?> withoutAiSearchResults(java.util.List<?> results) {
        try {
            if (results == null || !Config.isAiBlocked()) return results;
            java.util.List<Object> kept = new java.util.ArrayList<>(results.size());
            for (Object result : results) {
                String type = result == null ? "" : result.getClass().getName();
                if (!type.equals("com.instagram.model.direct.DirectSearchMetaAIResponse")
                        && !type.equals("com.instagram.model.direct.DirectSearchPrompt")) {
                    kept.add(result);
                }
            }
            return kept.size() == results.size() ? results : kept;
        } catch (Throwable ignored) {
            return results; // the results go through as Instagram sent them
        }
    }

    /**
     * Called with each hint of the Messages search bar ("Search or ask Meta AI"):
     * Android's "Search", in the app's language, instead.
     */
    public static String searchBarHint(String hint) {
        try {
            Context context = Config.getAppContext();
            if (!Config.isAiBlocked() || context == null) return hint;
            return context.getString(android.R.string.search_go);
        } catch (Throwable ignored) {
            return hint;
        }
    }

    /**
     * Called with a search bar as Instagram's search controller adds it to the
     * screen. A bar showing the Meta AI button is a Meta AI search bar: its hint
     * ("Search or ask Meta AI") becomes the box's own label ("Search"), the button
     * sending the query to Meta AI is left as empty room, and the Meta AI button,
     * which stands where the bar's hidden search glyph would be, gets the glyph's
     * icon and no longer opens Meta AI, so the bar keeps its layout.
     */
    public static void plainSearchIcon(View bar) {
        try {
            if (bar == null || !Config.isAiBlocked()) return;
            Context context = bar.getContext();
            int buttonId = resolveId(context, "meta_ai_search_btn");
            View button = buttonId == 0 ? null : bar.findViewById(buttonId);
            if (!(button instanceof android.widget.ImageView) || button.getVisibility() != View.VISIBLE) return;
            plainHint(context, bar);
            // The button beside the bar only sends the query to Meta AI: it goes,
            // keeping its room so the bar keeps its size.
            int sendId = resolveId(context, "meta_ai_share_button");
            View send = sendId == 0 ? null : bar.findViewById(sendId);
            if (send != null && send.getVisibility() == View.VISIBLE) send.setVisibility(View.INVISIBLE);
            int glyphId = resolveId(context, "search_bar_glyph");
            View glyph = glyphId == 0 ? null : bar.findViewById(glyphId);
            if (!(glyph instanceof android.widget.ImageView)) return;
            android.widget.ImageView ai = (android.widget.ImageView) button;
            android.widget.ImageView plain = (android.widget.ImageView) glyph;
            android.graphics.drawable.Drawable icon = plain.getDrawable();
            if (icon == null || icon.getConstantState() == null) return;
            ai.setImageDrawable(icon.getConstantState().newDrawable(context.getResources()).mutate());
            ai.setImageTintList(plain.getImageTintList());
            ai.setColorFilter(plain.getColorFilter());
            ai.setOnClickListener(null);
            ai.setClickable(false);
            ai.setContentDescription(null);
            ai.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
        } catch (Throwable ignored) {
            // the bar stays as Instagram set it
        }
    }

    /** The search box's hint: its own accessibility label, or Android's "Search". */
    private static void plainHint(Context context, View bar) {
        int boxId = resolveId(context, "search_bar_real_field");
        View found = boxId == 0 ? null : bar.findViewById(boxId);
        if (!(found instanceof android.widget.TextView)) return;
        android.widget.TextView box = (android.widget.TextView) found;
        CharSequence label = box.getContentDescription();
        CharSequence hint = box.getHint();
        box.setHint(label == null || label.length() == 0 || (hint != null && label.toString().equals(hint.toString()))
                ? context.getString(android.R.string.search_go) : label);
    }

    /** Takes the rows {@code unwanted} matches out of a list update. */
    private static void removeRows(Object update, java.util.function.Predicate<Object> unwanted) {
        try {
            if (update == null) return;
            java.lang.reflect.Field field = Quoicouview.updateList(update);
            if (field == null) return;
            @SuppressWarnings("unchecked")
            java.util.List<Object> rows = (java.util.List<Object>) field.get(update);
            if (rows == null) return;
            java.util.List<Object> kept = null;
            for (int i = 0; i < rows.size(); i++) {
                Object row = rows.get(i);
                if (unwanted.test(row)) {
                    if (kept == null) kept = new java.util.ArrayList<>(rows.subList(0, i));
                } else if (kept != null) {
                    kept.add(row);
                }
            }
            if (kept != null) field.set(update, kept);
        } catch (Throwable ignored) {
            // the list goes through as Instagram built it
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

    private static int storyCommentButtonId = -1;
    private static int commentComposerId = -1;

    /**
     * Comment controls with no flag of their own: the story viewer's comment
     * (bubble) button, and the "Add a comment…" bar under a reel opened on its own
     * (with its row, which only holds that bar and a camera shortcut).
     */
    private static void hideCommentButtons(View root) {
        try {
            if (storyCommentButtonId == -1) {
                storyCommentButtonId = resolveId(root.getContext(), "reel_viewer_comments_button");
                commentComposerId = resolveId(root.getContext(), "comment_composer_inner_layout");
            }
            hide(storyCommentButtonId == 0 ? null : root.findViewById(storyCommentButtonId));
            View composer = commentComposerId == 0 ? null : root.findViewById(commentComposerId);
            if (composer != null && composer.getParent() instanceof ViewGroup
                    && ((ViewGroup) composer.getParent()).getChildCount() == 1) {
                hide((View) composer.getParent());
            } else {
                hide(composer);
            }
        } catch (Throwable ignored) {
            // the controls stay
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

    /**
     * Hides buttons of the profile header's right-hand group. They have no id of
     * their own, so a button is told by its accessibility label: the Threads
     * button's names Threads ("Voir le profil sur Threads", "View profile on
     * Threads"), Muse's is "Muse". Both are brand names, left untranslated. Only
     * views hidden here are shown again.
     */
    static final class ProfileButtonHider implements ViewTreeObserver.OnGlobalLayoutListener {
        private final ViewGroup root;
        private final java.util.function.BooleanSupplier blocked;
        private final java.util.function.Predicate<String> label;
        private final java.util.Set<View> hidden =
                java.util.Collections.newSetFromMap(new java.util.WeakHashMap<View, Boolean>());

        ProfileButtonHider(ViewGroup root, java.util.function.BooleanSupplier blocked,
                           java.util.function.Predicate<String> label) {
            this.root = root;
            this.blocked = blocked;
            this.label = label;
        }

        @Override
        public void onGlobalLayout() {
            try {
                if (!blocked.getAsBoolean()) {
                    for (View view : hidden) view.setVisibility(View.VISIBLE);
                    hidden.clear();
                    return;
                }
                Context context = root.getContext();
                int groupId = resolveId(context, "right_action_bar_buttons");
                View window = root.getRootView();
                View group = groupId == 0 || window == null ? null : window.findViewById(groupId);
                if (!(group instanceof ViewGroup)) return;
                ViewGroup buttons = (ViewGroup) group;
                for (int i = 0; i < buttons.getChildCount(); i++) {
                    View button = buttons.getChildAt(i);
                    CharSequence description = button.getContentDescription();
                    if (description != null && label.test(description.toString())
                            && button.getVisibility() != View.GONE) {
                        button.setVisibility(View.GONE);
                        hidden.add(button);
                    }
                }
            } catch (Throwable ignored) {
                // Never let a hider take Instagram down.
            }
        }
    }

    /**
     * Gives the Search tab's search box a plain "Search" hint instead of "Search
     * with Meta AI".
     * The word is the box's own accessibility label, which Instagram translates
     * with the rest of the app, or Android's "Search" when the box has none. Only
     * hints changed here are put back.
     */
    static final class SearchHintFixer implements ViewTreeObserver.OnGlobalLayoutListener {
        private final ViewGroup root;
        private final java.util.Map<android.widget.TextView, CharSequence> changed = new java.util.WeakHashMap<>();

        SearchHintFixer(ViewGroup root) {
            this.root = root;
        }

        @Override
        public void onGlobalLayout() {
            try {
                if (!Config.isAiBlocked()) {
                    for (java.util.Map.Entry<android.widget.TextView, CharSequence> entry : changed.entrySet()) {
                        entry.getKey().setHint(entry.getValue());
                    }
                    changed.clear();
                    return;
                }
                // Only the Search tab's box: it sits in the layout of the hints shown in
                // turn, while other screens reuse the box's id with hints of their own.
                Context context = root.getContext();
                int scopeId = resolveId(context, "action_bar_search_hints_text_layout");
                int id = resolveId(context, "action_bar_search_edit_text");
                View window = root.getRootView();
                View scope = scopeId == 0 || window == null ? null : window.findViewById(scopeId);
                View found = id == 0 || scope == null ? null : scope.findViewById(id);
                if (!(found instanceof android.widget.TextView)) return;
                android.widget.TextView box = (android.widget.TextView) found;
                CharSequence hint = box.getHint();
                if (hint == null) return;
                CharSequence label = box.getContentDescription();
                String search = label == null || label.length() == 0 || label.toString().equals(hint.toString())
                        ? box.getContext().getString(android.R.string.search_go) : label.toString();
                if (hint.toString().equals(search)) return;
                if (!changed.containsKey(box)) changed.put(box, hint);
                box.setHint(search);
            } catch (Throwable ignored) {
                // Never let a hider take Instagram down.
            }
        }
    }

    /** Shows or hides the Home icon on every layout pass; see {@link #isHomeHidden}. */
    static final class HomeTabHider implements ViewTreeObserver.OnGlobalLayoutListener {
        private final ViewGroup root;

        HomeTabHider(ViewGroup root) {
            this.root = root;
        }

        @Override
        public void onGlobalLayout() {
            ViewGroup bar = tabBar(root);
            if (bar == null) return;
            int visibility = isHomeHidden(bar) ? View.GONE : View.VISIBLE;
            for (int i = 0; i < bar.getChildCount(); i++) {
                View tab = bar.getChildAt(i);
                if ("feed_tab".equals(tabName(tab)) && tab.getVisibility() != visibility) {
                    tab.setVisibility(visibility);
                }
            }
        }
    }

    /**
     * Applies GONE/VISIBLE to one or more named views on every layout pass,
     * driven by a block_* preference. Toggling the preference off restores the
     * views on the next pass.
     */
    static final class VisibilityHider implements ViewTreeObserver.OnGlobalLayoutListener {
        private final ViewGroup root;
        private final String key;
        private final boolean defaultValue;
        private final boolean invert;
        private final String scope;
        private final String[] names;

        VisibilityHider(ViewGroup root, String key, String... names) {
            this(root, key, true, false, null, names);
        }

        /**
         * @param defaultValue value used when the preference is unset
         * @param invert       when true the preference means "shown" rather than
         *                     "hidden" (used for the nav_show_* toggles)
         * @param scope        optional container resource name to search within,
         *                     so a view id reused elsewhere is only touched inside it
         */
        VisibilityHider(ViewGroup root, String key, boolean defaultValue, boolean invert,
                        String scope, String... names) {
            this.root = root;
            this.key = key;
            this.defaultValue = defaultValue;
            this.invert = invert;
            this.scope = scope;
            this.names = names;
        }

        @Override
        public void onGlobalLayout() {
            Context context = root.getContext();
            if (context == null) return;
            // Search the whole window, not just the tab bar: some targets (the
            // Instants "+" overlay and the Notes tray) live in the DM-inbox
            // subtree, which is a sibling of the tab bar, not a descendant. The
            // tab bar's ViewTreeObserver still fires for those layout passes.
            View searchRoot = root.getRootView();
            if (searchRoot == null) searchRoot = root;
            // Optionally narrow the search to a named container, so a view id that
            // is reused elsewhere in the window is only touched inside that subtree.
            if (scope != null) {
                int scopeId = resolveId(context, scope);
                View scopeView = scopeId == 0 ? null : searchRoot.findViewById(scopeId);
                if (scopeView == null) return; // container not on this screen; leave everything alone
                searchRoot = scopeView;
            }
            // Nav icons go through Config, which knows the ones a mode forces.
            boolean pref = key.startsWith("nav_show_") ? Config.isNavTabShown(key)
                    : Config.getBlocked(key, defaultValue);
            boolean hidden = invert ? !pref : pref; // invert: pref true = shown
            int visibility = hidden ? View.GONE : View.VISIBLE;
            for (String name : names) {
                int id = resolveId(context, name);
                if (id == 0) continue;
                View view = searchRoot.findViewById(id);
                if (view != null) view.setVisibility(visibility);
            }
        }
    }

    /**
     * Hides the "Friends" tab — the friend lane, shown as a label plus a facepile
     * of avatars next to "Reels" — from the Reels viewer's top action bar.
     *
     * Instagram only gates it on a server flag
     * ({@code friends_lane_floating_pogs_entrypoint_enabled}) reachable from an
     * internal developer menu, so there is nothing to intercept: the entry point
     * is removed from the view tree instead.
     *
     * The tabs carry no per-tab resource id, so they are addressed by position:
     * {@code clips_viewer_action_bar} holds {@code action_bar_tab_layout}, a
     * horizontal scroller wrapping a single row with one child per tab, Reels
     * first and any lane appended after it. Everything past the first tab is
     * hidden, so a second lane would go with it. The search is scoped to the
     * clips action bar because {@code action_bar_tab_layout} is a generic id
     * reused by other tabbed surfaces.
     */
    static final class FriendsLaneHider implements ViewTreeObserver.OnGlobalLayoutListener {
        private final ViewGroup root;

        FriendsLaneHider(ViewGroup root) {
            this.root = root;
        }

        @Override
        public void onGlobalLayout() {
            Context context = root.getContext();
            if (context == null) return;
            View searchRoot = root.getRootView();
            if (searchRoot == null) searchRoot = root;

            int barId = resolveId(context, "clips_viewer_action_bar");
            if (barId == 0) return;
            View bar = searchRoot.findViewById(barId);
            if (bar == null) return; // not on the Reels surface right now

            int tabsId = resolveId(context, "action_bar_tab_layout");
            if (tabsId == 0) return;
            View tabs = bar.findViewById(tabsId);
            if (!(tabs instanceof ViewGroup)) return;

            ViewGroup strip = (ViewGroup) tabs;
            // Step through the scroller to the row that actually holds the tabs.
            if (strip instanceof HorizontalScrollView && strip.getChildCount() == 1
                    && strip.getChildAt(0) instanceof ViewGroup) {
                strip = (ViewGroup) strip.getChildAt(0);
            }

            int visibility = Config.isFriendsLaneBlocked() ? View.GONE : View.VISIBLE;
            for (int i = 1; i < strip.getChildCount(); i++) {
                strip.getChildAt(i).setVisibility(visibility);
            }
        }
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
                int id = resolveId(context, target);
                if (id == 0) {
                    detach(); // not present in this build
                    return;
                }
                // Search the whole window so action-bar entries are reachable too.
                view = root.getRootView().findViewById(id);
            }
            if (view == null) {
                if (++attempts >= MAX_ATTEMPTS) detach();
                return; // not laid out yet; retry up to the bound
            }

            view.performClick();
            done = true;
            detach();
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
