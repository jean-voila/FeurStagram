package com.feurstagram.extension;

import android.app.Activity;
import android.app.Dialog;
import android.animation.ValueAnimator;
import android.content.Context;
import android.content.Intent;
import android.graphics.Color;
import android.graphics.drawable.Drawable;
import android.net.Uri;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.view.Window;
import android.view.animation.DecelerateInterpolator;
import android.view.animation.AccelerateInterpolator;
import android.widget.Button;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.RadioButton;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;

import java.lang.ref.WeakReference;
import java.util.ArrayList;
import java.util.List;

/**
 * Feurstagram settings, shown as a full-screen page when the Home tab (or, with
 * Home hidden, the first tab on the bar) is long-pressed. Built in code
 * with {@link Ui} and persisted through {@link Config}; the settings themselves are
 * declared in {@link Toggle}.
 */
public final class Settings {

    private Settings() {}

    /**
     * Install the Feurstagram entry points off the bottom tab bar: the settings
     * button of the profile header, the long-press settings gesture, the UI
     * hiders, and the launch update check. The tab bar is
     * just a stable handle into the window's view tree.
     */
    public static void installHomeTabWatcher(ViewGroup tabBar) {
        if (tabBar == null) return;
        Activities.track(tabBar.getContext());
        Grayscale.install(tabBar.getContext());
        Hiders.installCommentButtonHider();
        TimerPill.install(tabBar.getContext());
        LayoutPasses passes = new LayoutPasses().then("settings gesture", new HomeTabWatcher(tabBar));
        ProfileSettingsButton.addSteps(passes, tabBar);
        Hiders.addSteps(passes, tabBar);
        MetaAi.addSteps(passes, tabBar);
        Quoicouview.addSteps(passes, tabBar);
        passes.installOn(tabBar);
        // Cold-start landing-page redirect.
        tabBar.getViewTreeObserver().addOnGlobalLayoutListener(new Hiders.LandingWatcher(tabBar));
        // Keep swipes off the pages whose tab was hidden.
        HiddenTabSwipeSkipper.install(tabBar);
        Context activity = getActivityContext(tabBar);
        // The page announcing the new official account comes first, then the card
        // presenting Quoicouview mode; "What's new" waits until both are dismissed.
        NewAccountPage.maybeShow(activity, () ->
                QuoicouviewIntro.maybeShow(activity, () -> UpdateChecker.checkWhatsNew(activity)));
        UpdateChecker.check(activity);
    }

    /**
     * The live Activity hosting {@code view}, found by window token when the view's
     * own context is not it (pre-inflated layouts, a view kept across an Activity
     * re-creation). Falls back to the view's context when no Activity is alive.
     */
    public static Context getActivityContext(View view) {
        if (view == null) return null;
        Activity activity = Activities.forView(view);
        return activity != null ? activity : view.getContext();
    }

    /** How far the settings page rises while it opens. */
    private static final int OPEN_RISE_DP = 32;
    /** Length of the settings page's opening animation. */
    private static final long OPEN_DURATION_MS = 280L;

    /** The settings window currently up, so a second tap does not stack another. */
    private static WeakReference<SettingsDialog> openDialog = new WeakReference<>(null);
    /** Set while an opening waits for its Activity's window. */
    private static boolean opening;
    /** How many frames an opening may wait for the Activity's window. */
    private static final int OPEN_ATTEMPTS = 20;

    public static void show(Context context) {
        if (context == null || opening) return;
        SettingsDialog current = openDialog.get();
        if (current != null && current.isShowing()) return;
        show(context, 0);
    }

    /**
     * Open the settings over a live Activity. A dialog needs that Activity's
     * window token, which is missing while the Activity is being (re)created, so
     * the opening waits a few frames for it instead of failing.
     */
    private static void show(Context context, int attempt) {
        Activity activity = Activities.forContext(context);
        if (activity == null) {
            opening = false;
            unavailable(context, null);
            return;
        }
        if (!Activities.hasWindow(activity)) {
            if (attempt >= OPEN_ATTEMPTS) {
                opening = false;
                unavailable(activity, null);
                return;
            }
            opening = true;
            new android.os.Handler(android.os.Looper.getMainLooper())
                    .postDelayed(() -> show(context, attempt + 1), 50L);
            return;
        }
        opening = false;
        SettingsDialog dialog = null;
        try {
            dialog = new SettingsDialog(activity);
            dialog.requestWindowFeature(Window.FEATURE_NO_TITLE);
            View content = buildContent(activity, dialog);
            dialog.page = content;
            dialog.setContentView(content);

            // Opening animation: the page rises and fades in over Instagram. The window
            // itself stays transparent (the page paints its own background), so what is
            // behind shows through until the page has settled.
            content.setAlpha(0f);
            content.setTranslationY(Ui.dp(activity, OPEN_RISE_DP));
            dialog.setOnShowListener(d -> content.animate()
                    .alpha(1f)
                    .translationY(0f)
                    .setDuration(OPEN_DURATION_MS)
                    .setInterpolator(new DecelerateInterpolator(2f))
                    .start());

            // Intercept Back (incl. predictive-back gesture) to restart on change.
            dialog.setOnCancelListener(d -> {
                if (Config.isRestartPending()) {
                    CacheCleaner.clearAndRestart(activity);
                }
            });

            Ui.styleWindow(dialog, Color.TRANSPARENT, 0f);
            dialog.show();
            openDialog = new WeakReference<>(dialog);
        } catch (Throwable t) {
            if (dialog != null) {
                try { dialog.dismiss(); } catch (Throwable ignored) { /* never shown */ }
            }
            unavailable(activity, t);
        }
    }

    private static void unavailable(Context context, Throwable cause) {
        android.util.Log.w("FeurStagram", "settings could not open", cause);
        Context target = context != null ? context : Config.getAppContext();
        if (target != null) {
            Toast.makeText(target.getApplicationContext(), "Feurstagram settings unavailable here",
                    Toast.LENGTH_LONG).show();
        }
    }

    // --- The settings page ----------------------------------------------------

    /**
     * The settings window. Its pages share one dialog: Back on a section page
     * returns to the overview instead of closing settings. The platform routes
     * both the Back key and the predictive-back gesture through onBackPressed.
     */
    private static final class SettingsDialog extends Dialog {
        /** Set while a section page is open. */
        Runnable onBack;
        View page;
        private boolean closing;

        SettingsDialog(Context context) {
            super(context, android.R.style.Theme_Material_NoActionBar);
        }

        @Override
        @SuppressWarnings("deprecation")
        public void onBackPressed() {
            if (onBack != null) {
                onBack.run();
                return;
            }
            cancel();
        }

        @Override
        public void cancel() {
            if (closing) return;
            if (page == null || !isShowing() || !ValueAnimator.areAnimatorsEnabled()) {
                super.cancel();
                return;
            }
            closing = true;
            page.animate().cancel();
            page.animate().alpha(0f).translationY(Ui.dp(getContext(), OPEN_RISE_DP))
                    .setDuration(200L)
                    .setInterpolator(new AccelerateInterpolator(1.5f))
                    .withEndAction(this::finishCancel).start();
        }

        private void finishCancel() {
            super.cancel();
        }
    }

    /** Fills a section page's column. */
    interface SectionBuilder {
        void build(Context context, LinearLayout column);
    }

    /** How far a page slides while it is swapped in. */
    private static final int PAGE_SLIDE_DP = 24;
    /** Length of the page swap. */
    private static final long PAGE_SWAP_MS = 180L;

    /**
     * The settings pages: an overview of sections, each opening its own page in
     * the same window. Header, scroller and the pinned action row are shared;
     * only the title, the back arrow and the column's rows change.
     */
    static final class Pages {
        final Context context;
        final SettingsDialog dialog;
        final boolean hardcore;
        final View back;
        final TextView title;
        final TextView subtitle;
        final ScrollView scroll;
        final LinearLayout column;

        Pages(Context context, SettingsDialog dialog, boolean hardcore, View back, TextView title,
              TextView subtitle, ScrollView scroll, LinearLayout column) {
            this.context = context;
            this.dialog = dialog;
            this.hardcore = hardcore;
            this.back = back;
            this.title = title;
            this.subtitle = subtitle;
            this.scroll = scroll;
            this.column = column;
        }

        void showOverview(boolean animate) {
            dialog.onBack = null;
            back.setVisibility(View.GONE);
            title.setText("Feurstagram");
            subtitle.setText(hardcore
                    ? "Permanent lock is on. You can tighten blocks but not loosen them. "
                            + "Reinstall to fully unlock."
                    : "Choose what to hide. Tap Done to clear the cache and restart.");
            swap(animate, -1, () -> buildOverview(context, column, this));
        }

        void open(String name, String support, SectionBuilder builder) {
            dialog.onBack = () -> showOverview(true);
            back.setVisibility(View.VISIBLE);
            title.setText(name);
            subtitle.setText(support);
            swap(true, 1, () -> builder.build(context, column));
        }

        /** Rebuild the column, sliding in from the side the user is heading to. */
        private void swap(boolean animate, int direction, Runnable fill) {
            column.removeAllViews();
            fill.run();
            scroll.scrollTo(0, 0);
            if (!animate) return;
            column.setAlpha(0f);
            column.setTranslationX(direction * Ui.dp(context, PAGE_SLIDE_DP));
            column.animate().alpha(1f).translationX(0f).setDuration(PAGE_SWAP_MS)
                    .setInterpolator(new DecelerateInterpolator(2f)).start();
        }
    }

    private static View buildContent(Context context, SettingsDialog dialog) {
        // Snapshot block state so the permanent lock freezes only what's blocked now.
        Config.captureBaseline();
        boolean hardcore = Config.isHardcoreMode();

        final LinearLayout root = new LinearLayout(context);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setBackgroundColor(Ui.SURFACE);
        Ui.applyPageInsets(root, 20, 12, Ui.CONTENT_MAX_WIDTH_DP);

        LinearLayout header = new LinearLayout(context);
        header.setOrientation(LinearLayout.VERTICAL);
        header.setPadding(Ui.dp(context, 4), Ui.dp(context, 12), Ui.dp(context, 4), Ui.dp(context, 4));
        root.addView(header);

        // Back arrow above the title, aligned with it: the 48dp touch target
        // reaches 12dp past the column's edge, as an M3 top app bar's does.
        ImageView back = new ImageView(context);
        back.setImageDrawable(Ui.igIcon(context, Ui.ON_SURFACE, "instagram_arrow_left_pano_outline_24",
                "instagram_arrow_left_outline_24"));
        back.setScaleType(ImageView.ScaleType.CENTER);
        back.setContentDescription("Back");
        back.setBackground(Ui.ripple(Ui.RIPPLE, Ui.oval(Color.TRANSPARENT)));
        LinearLayout.LayoutParams backLp = new LinearLayout.LayoutParams(Ui.dp(context, 48), Ui.dp(context, 48));
        backLp.setMargins(-Ui.dp(context, 12), 0, 0, Ui.dp(context, 4));
        header.addView(back, backLp);

        TextView title = new TextView(context);
        Ui.headline(title);
        header.addView(title);

        TextView subtitle = new TextView(context);
        Ui.body(subtitle);
        subtitle.setPadding(0, Ui.dp(context, 6), 0, 0);
        header.addView(subtitle);

        ScrollView scroll = new ScrollView(context);
        scroll.setVerticalScrollBarEnabled(false);
        // The fading edge is drawn inside the scroller's padding, so bottom
        // padding here would leave a band of unfaded rows under the fade. The
        // breathing room goes on the content instead, keeping the fade flush
        // with the scroller's edge, right above the action row.
        scroll.setVerticalFadingEdgeEnabled(true);
        scroll.setFadingEdgeLength(Ui.dp(context, 28));
        LinearLayout column = new LinearLayout(context);
        column.setOrientation(LinearLayout.VERTICAL);
        column.setPadding(0, 0, 0, Ui.dp(context, 12));
        scroll.addView(column);
        root.addView(scroll, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f));

        Pages pages = new Pages(context, dialog, hardcore, back, title, subtitle, scroll, column);
        back.setOnClickListener(v -> pages.showOverview(true));
        pages.showOverview(false);

        // Pinned action bar, on every page, so Done is always one tap away. Two
        // equal pills rather than end-aligned buttons: it cannot overflow, however
        // narrow the screen or long the label.
        LinearLayout actions = new LinearLayout(context);
        actions.setOrientation(LinearLayout.HORIZONTAL);
        LinearLayout.LayoutParams actionsLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        actionsLp.setMargins(0, Ui.dp(context, 12), 0, 0);
        root.addView(actions, actionsLp);

        Button lock = Ui.makeButton(context, "Permanent lock", Ui.SURFACE_CONTAINER_HIGH, Ui.ON_SURFACE, true);
        lock.setOnClickListener(v -> {
            dialog.dismiss();
            confirmHardcore(context);
        });
        if (hardcore) {
            lock.setEnabled(false);
            lock.setAlpha(0.38f);
        }
        actions.addView(lock, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

        View spacer = new View(context);
        actions.addView(spacer, new LinearLayout.LayoutParams(Ui.dp(context, 8), 1));

        Button done = Ui.makeButton(context, "Done", Ui.PRIMARY, Ui.ON_PRIMARY, true);
        done.setOnClickListener(v -> {
            dialog.dismiss();
            onDone(context);
        });
        actions.addView(done, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

        return root;
    }

    // --- The overview and its sections -----------------------------------------

    private static void buildOverview(Context context, LinearLayout column, Pages pages) {
        // What the red dot on the settings button is about, first thing on the page.
        String pending = null;
        try {
            pending = UpdateChecker.pendingVersion();
        } catch (Throwable ignored) {
            // no update row rather than no settings
        }
        if (pending != null) {
            LinearLayout update = Ui.addSection(context, column, "Update");
            Ui.addSectionRow(context, update, "download", "Update available",
                    "FeurStagram " + pending + " is out",
                    () -> UpdateChecker.openPendingUpdate(context));
            Ui.sealGroup(context, update);
        }

        LinearLayout experimental = Ui.addSection(context, column, "Experimental feature");
        addRow(context, experimental, Toggle.QUOICOUVIEW, Config.isQuoicouviewEnabled(), null);
        if (!Config.isQuoicouviewAvailable()) Ui.greyOut(experimental.getChildAt(experimental.getChildCount() - 1));
        Ui.sealGroup(context, experimental);

        LinearLayout content = Ui.addSection(context, column, "Content");
        List<Toggle> surfaces = Toggle.in(Toggle.Family.SURFACE);
        Ui.addSectionRow(context, content, "eye_off", "Blocked surfaces",
                countOn(surfaces) + " of " + surfaces.size() + " hidden",
                () -> pages.open("Blocked surfaces", "Hide parts of Instagram.", Settings::buildSurfaces));
        Ui.addSectionRow(context, content, "timer", "Unlock timer", TimerSettings.summary(),
                () -> pages.open("Unlock timer", "Time to use blocked surfaces again.", TimerSettings::build));
        Ui.addSectionRow(context, content, "layout", "Navigation bar", navSummary(context),
                () -> pages.open("Navigation bar", "Choose the icons on the bottom bar.", Settings::buildNav));
        Ui.addSectionRow(context, content, "home", "Feed",
                Config.isFollowingFeedOnly() ? "Following only" : "Recommended",
                () -> pages.open("Feed", "How the home feed is put together.", Settings::buildFeed));
        Ui.addSectionRow(context, content, "flag", "Landing page", landingLabel(Config.getLandingPage()),
                () -> pages.open("Landing page", "Where Instagram opens on a cold start.",
                        Settings::buildLanding));
        Ui.sealGroup(context, content);

        LinearLayout app = Ui.addSection(context, column, "App");
        Ui.addSectionRow(context, app, "shield", "Privacy", privacySummary(),
                () -> pages.open("Privacy", "What Instagram learns about how you use it.",
                        Settings::buildPrivacy));
        Ui.addSectionRow(context, app, "moon", "Display and popups", displaySummary(),
                () -> pages.open("Display and popups", "How Instagram looks and talks to you.",
                        Settings::buildDisplay));
        Ui.addSectionRow(context, app, "download", "Updates",
                Config.isAutoUpdateEnabled() ? "Automatic check on" : "Automatic check off",
                () -> pages.open("Updates", "Keep Feurstagram current.", Settings::buildUpdates));
        Ui.addSectionRow(context, app, "heart", "Support", "Help keep the project going",
                () -> pages.open("Support", "FeurStagram is free and open source.", Settings::buildSupport));
        Ui.sealGroup(context, app);
    }

    private static int countOn(List<Toggle> toggles) {
        int on = 0;
        for (Toggle toggle : toggles) {
            if (toggle.isOn()) on++;
        }
        return on;
    }

    /** One connected group holding a row for each setting of a family. */
    private static void addFamily(Context context, LinearLayout column, String title, Toggle.Family family,
                                  Runnable onChanged) {
        LinearLayout group = title == null ? Ui.addGroup(context, column) : Ui.addSection(context, column, title);
        for (Toggle toggle : Toggle.in(family)) addRow(context, group, toggle, toggle.isOn(), onChanged);
        Ui.sealGroup(context, group);
    }

    private static void buildSurfaces(Context context, LinearLayout column) {
        addFamily(context, column, null, Toggle.Family.SURFACE, null);
    }

    private static void buildNav(Context context, LinearLayout column) {
        Ui.addSectionLabel(context, column, "Preview");
        NavPreview preview = new NavPreview(context);
        column.addView(preview.view);

        LinearLayout nav = Ui.addSection(context, column, "Icons");
        for (Toggle icon : Toggle.in(Toggle.Family.NAV)) addRow(context, nav, icon, icon.isOn(), preview::refresh);
        Ui.sealGroup(context, nav);

        // Instagram drops tabs between versions (451 has no Create tab). A toggle
        // for a tab the live bar does not have would do nothing, so it is greyed
        // out; outside the app the order is a guess and every row stays live.
        String[] tabs = {"feed_tab", "search_tab", "clips_tab", "creation_tab", "direct_tab", "profile_tab"};
        if (NavPreview.isLive(context)) {
            List<String> present = NavPreview.barOrder(context);
            for (int i = 0; i < tabs.length && i < nav.getChildCount(); i++) {
                if (!present.contains(tabs[i])) Ui.greyOut(nav.getChildAt(i));
            }
        }
        // Quoicouview mode decides these two itself: Home off, Messages on.
        if (Config.isQuoicouviewEnabled()) {
            for (int i = 0; i < tabs.length && i < nav.getChildCount(); i++) {
                if (tabs[i].equals("feed_tab") || tabs[i].equals("direct_tab")) Ui.greyOut(nav.getChildAt(i));
            }
        }
    }

    private static void buildFeed(Context context, LinearLayout column) {
        addFamily(context, column, null, Toggle.Family.FEED, null);
    }

    private static void buildLanding(Context context, LinearLayout column) {
        LinearLayout landing = Ui.addGroup(context, column);
        buildLandingOptions(context, landing, new Runnable[1]);
        Ui.sealGroup(context, landing);
    }

    private static void buildDisplay(Context context, LinearLayout column) {
        addFamily(context, column, null, Toggle.Family.DISPLAY, null);
    }

    private static void buildPrivacy(Context context, LinearLayout column) {
        addFamily(context, column, null, Toggle.Family.PRIVACY, null);
        addFamily(context, column, "Ghost mode", Toggle.Family.GHOST, null);
    }

    private static String privacySummary() {
        List<Toggle> ghost = Toggle.in(Toggle.Family.GHOST);
        int on = countOn(ghost);
        return (Config.isTelemetryBlocked() ? "Telemetry blocked" : "Telemetry allowed")
                + (Config.isExternalLinksEnabled() ? ", links open outside" : "")
                + (on == 0 ? "" : ", ghost mode " + on + " of " + ghost.size());
    }

    private static void buildUpdates(Context context, LinearLayout column) {
        addFamily(context, column, null, Toggle.Family.UPDATES, null);

        Button checkUpdate = Ui.makeButton(context, "Check for updates", Ui.SURFACE_CONTAINER_HIGH, Ui.ON_SURFACE, true);
        checkUpdate.setOnClickListener(v -> UpdateChecker.checkNow(context));
        column.addView(checkUpdate, Ui.stackedButtonParams(context, 12));
    }

    private static void buildSupport(Context context, LinearLayout column) {
        Button sponsors = Ui.makeButton(context, "Donate on GitHub Sponsors", 0, Ui.ON_SURFACE, false);
        sponsors.setBackground(Ui.outlined(context, Ui.OUTLINE_VARIANT));
        sponsors.setOnClickListener(v -> openUrl(context, "https://github.com/sponsors/jean-voila"));
        column.addView(sponsors, Ui.stackedButtonParams(context, 16));

        Button coffee = Ui.makeButton(context, "☕  Buy me a coffee", Ui.SURFACE_CONTAINER_HIGH, Ui.ON_SURFACE, true);
        coffee.setOnClickListener(v -> openUrl(context, "https://buymeacoffee.com/jean_voila"));
        column.addView(coffee, Ui.stackedButtonParams(context, 10));

        Button star = Ui.makeButton(context, "Star FeurStagram on GitHub", 0, Ui.ON_SURFACE, false);
        star.setBackground(Ui.outlined(context, Ui.OUTLINE_VARIANT));
        star.setOnClickListener(v -> openUrl(context, "https://github.com/jean-voila/FeurStagram"));
        column.addView(star, Ui.stackedButtonParams(context, 10));
    }

    private static String displaySummary() {
        String dark = Config.isForceSdr() ? "Force dark on" : "Force dark off";
        String popups = Config.arePopupsHidden() ? "popups hidden" : "popups shown";
        return dark + ", " + popups + (Config.isGrayscale() ? ", grayscale" : "");
    }

    private static String landingLabel(String value) {
        // "home" with the Home icon hidden: the landing redirect opens the first icon.
        if (!Config.isLandingAvailable(value)) return "First icon on the bar";
        for (int i = 0; i < LANDING_VALUES.length; i++) {
            if (LANDING_VALUES[i].equals(value)) return LANDING_LABELS[i];
        }
        return LANDING_LABELS[0];
    }

    /** The shown icons, in bar order, e.g. "Home, Messages, Search, Profile". */
    private static String navSummary(Context context) {
        StringBuilder out = new StringBuilder();
        try {
            for (String tab : NavPreview.barOrder(context)) {
                if (!NavPreview.isShown(tab)) continue;
                if (out.length() > 0) out.append(", ");
                out.append(NavPreview.label(tab));
            }
        } catch (Throwable ignored) {
            // the live bar could not be read; the page still opens
        }
        return out.toString();
    }

    /**
     * A live picture of the bottom bar: the icons that will show, in the order
     * Instagram lays them out, redrawn as the toggles below change.
     */
    private static final class NavPreview {
        private static final String[] DEFAULT_ORDER = {
                "feed_tab", "clips_tab", "direct_tab", "search_tab", "creation_tab", "profile_tab",
        };

        final LinearLayout view;
        private final Context context;
        private final List<String> order;

        NavPreview(Context context) {
            this.context = context;
            this.order = barOrder(context);
            view = new LinearLayout(context);
            view.setOrientation(LinearLayout.HORIZONTAL);
            view.setGravity(Gravity.CENTER_VERTICAL);
            view.setMinimumHeight(Ui.dp(context, 64));
            view.setPadding(Ui.dp(context, 8), Ui.dp(context, 8), Ui.dp(context, 8), Ui.dp(context, 8));
            view.setBackground(Ui.roundedRect(Ui.SURFACE_CONTAINER, Ui.CORNER_L, context));
            view.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS);
            refresh();
        }

        void refresh() {
            view.removeAllViews();
            for (String tab : order) {
                if (!isShown(tab)) continue;
                Drawable glyph = glyph(context, tab);
                if (glyph == null) continue;
                ImageView icon = new ImageView(context);
                icon.setImageDrawable(glyph);
                icon.setScaleType(ImageView.ScaleType.CENTER);
                view.addView(icon, new LinearLayout.LayoutParams(0, Ui.dp(context, 48), 1f));
            }
        }

        /** Whether the live tab bar can be read, so {@link #barOrder} is Instagram's own. */
        static boolean isLive(Context context) {
            if (!(context instanceof Activity)) return false;
            return Hiders.tabBar(((Activity) context).getWindow().getDecorView()) != null;
        }

        /** The tab ids in the live bar's order, or a fixed order outside the app. */
        static List<String> barOrder(Context context) {
            List<String> out = new ArrayList<>();
            if (context instanceof Activity) {
                ViewGroup group = Hiders.tabBar(((Activity) context).getWindow().getDecorView());
                if (group != null) {
                    for (int i = 0; i < group.getChildCount(); i++) {
                        int id = group.getChildAt(i).getId();
                        if (id == View.NO_ID) continue;
                        try {
                            out.add(context.getResources().getResourceEntryName(id));
                        } catch (Throwable ignored) {
                            // unnamed child: not a tab
                        }
                    }
                }
            }
            if (out.isEmpty()) {
                for (String tab : DEFAULT_ORDER) out.add(tab);
            }
            return out;
        }

        static boolean isShown(String tab) {
            String key = Config.navKeyForTab(tab);
            return key != null && Config.isNavTabShown(key);
        }

        static String label(String tab) {
            switch (tab) {
                case "feed_tab": return "Home";
                case "clips_tab": return "Reels";
                case "direct_tab": return "Messages";
                case "search_tab": return "Search";
                case "creation_tab": return "Create";
                case "profile_tab": return "Profile";
                default: return tab;
            }
        }

        private static Drawable glyph(Context context, String tab) {
            switch (tab) {
                case "feed_tab": return Ui.igIcon(context, Ui.ON_SURFACE, "instagram_home_pano_filled_24",
                        "instagram_home_pano_outline_24");
                case "clips_tab": return Ui.igIcon(context, Ui.ON_SURFACE, "instagram_reels_pano_outline_24");
                case "direct_tab": return Ui.igIcon(context, Ui.ON_SURFACE, "instagram_direct_pano_outline_24",
                        "instagram_direct_outline_24");
                case "search_tab": return Ui.igIcon(context, Ui.ON_SURFACE, "instagram_search_pano_outline_24");
                case "creation_tab": return Ui.igIcon(context, Ui.ON_SURFACE, "instagram_add_pano_outline_24",
                        "instagram_add_outline_24");
                case "profile_tab": return Ui.igIcon(context, Ui.ON_SURFACE, "instagram_user_pano_outline_24");
                default: return null;
            }
        }
    }

    private static void onDone(Context context) {
        if (context == null) return;
        // A pending change restarts straight away (no dialog to back out of).
        if (Config.isRestartPending()) {
            CacheCleaner.clearAndRestart(context);
            return;
        }
        Ui.showConfirm(context, "Restart Instagram?",
                "Feurstagram will clear the cache and restart the app to apply your changes.",
                "Restart", Ui.PRIMARY, Ui.ON_PRIMARY,
                () -> CacheCleaner.clearAndRestart(context));
    }

    private static void confirmHardcore(Context context) {
        if (context == null) return;
        if (Config.isHardcoreMode()) {
            Toast.makeText(context, "Permanent lock is already enabled", Toast.LENGTH_LONG).show();
            return;
        }
        Ui.showConfirm(context, "Enable permanent lock?",
                "This is permanent for this installation. You will no longer be able to "
                        + "re-enable Home feed, Explore, Reels or Stories, or turn off Following feed "
                        + "only, without reinstalling the app.",
                "Enable lock", Ui.ERROR, Ui.ON_ERROR,
                () -> {
                    Config.enableHardcoreMode();
                    Toast.makeText(context,
                            "Permanent lock enabled. Reinstall the app to unlock content.",
                            Toast.LENGTH_LONG).show();
                });
    }

    private static void openUrl(Context context, String url) {
        if (context == null) return;
        try {
            Intent intent = new Intent(Intent.ACTION_VIEW, Uri.parse(url));
            intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
            context.startActivity(intent);
        } catch (Throwable t) {
            Toast.makeText(context, "No browser available", Toast.LENGTH_LONG).show();
        }
    }

    /**
     * @param value     what the switch shows; not always the stored value (a mode the
     *                  permanent lock keeps from applying)
     * @param onChanged run after the preference is written, or null
     */
    private static void addRow(Context context, LinearLayout parent, Toggle setting, boolean value,
                               Runnable onChanged) {
        String key = setting.key;
        LinearLayout row = Ui.makeRow(context, parent, setting.label, setting.support);

        ExpressiveSwitch toggle = new ExpressiveSwitch(context);
        toggle.setChecked(value);
        toggle.setContentDescription(setting.label);
        toggle.setOnCheckedChangeListener((btn, isChecked) -> {
            // Hardcore: a frozen surface cannot be revealed; snap it back to hidden.
            if (Config.isHardcoreMode() && Config.isLockable(key)
                    && !Config.hidesSurface(key, isChecked) && Config.wasHiddenAtBaseline(key)) {
                btn.setChecked(!isChecked);
                return;
            }
            Config.setBlocked(key, isChecked);
            Config.setNeedsRestart();
            if (onChanged != null) onChanged.run();
        });
        row.addView(toggle);
        row.setOnClickListener(v -> {
            if (toggle.isEnabled()) toggle.toggle();
        });

        // Freeze rows whose surface is already hidden under the permanent lock.
        if (Config.isLockable(key) && Config.isHardcoreMode() && Config.hidesSurface(key, value)) {
            toggle.setEnabled(false);
            row.setEnabled(false);
            row.setClickable(false);
            row.setAlpha(0.38f);
        }
    }

    // --- Landing page picker --------------------------------------------------

    private static final String[] LANDING_VALUES = {"home", "search", "direct", "profile"};
    private static final String[] LANDING_LABELS = {"Home feed", "Search", "Direct messages", "Profile"};

    /**
     * @param landingSync out-parameter: receives a runnable that re-checks which
     *                    options are still selectable, for the nav rows to call
     *                    when they hide or show a tab
     */
    private static void buildLandingOptions(Context context, LinearLayout group, Runnable[] landingSync) {
        final List<View> rows = new ArrayList<>();
        final List<RadioButton> marks = new ArrayList<>();

        for (int i = 0; i < LANDING_VALUES.length; i++) {
            final String value = LANDING_VALUES[i];
            LinearLayout row = Ui.makeRow(context, group, LANDING_LABELS[i], null);

            RadioButton mark = new RadioButton(context);
            mark.setClickable(false);
            mark.setFocusable(false);
            mark.setButtonTintList(Ui.buildStateList(Ui.PRIMARY, Ui.OUTLINE));
            row.addView(mark);

            rows.add(row);
            marks.add(mark);

            row.setOnClickListener(v -> {
                if (!Config.isLandingAvailable(value)) return;
                Config.setLandingPage(value);
                Config.setNeedsRestart();
                if (landingSync[0] != null) landingSync[0].run();
            });
        }

        // A surface whose nav icon is hidden is not a landing page you can choose:
        // it would hand back exactly what was hidden, and under the permanent lock
        // the picker was the one way left to reach a frozen surface (issue #116).
        landingSync[0] = () -> {
            String current = Config.getLandingPage();
            for (int i = 0; i < LANDING_VALUES.length; i++) {
                boolean available = Config.isLandingAvailable(LANDING_VALUES[i]);
                View row = rows.get(i);
                row.setEnabled(available);
                row.setAlpha(available ? 1f : 0.38f);
                marks.get(i).setChecked(available && LANDING_VALUES[i].equals(current));
            }
        };
        landingSync[0].run();
    }

    // --- Type, shape and control helpers --------------------------------------
}
