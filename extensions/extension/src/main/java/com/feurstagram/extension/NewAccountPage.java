package com.feurstagram.extension;

import android.app.Activity;
import android.app.Dialog;
import android.content.Context;
import android.content.Intent;
import android.net.Uri;
import android.os.Handler;
import android.graphics.Outline;
import android.graphics.drawable.Drawable;
import android.os.Looper;
import android.util.TypedValue;
import android.view.View;
import android.view.ViewGroup;
import android.view.ViewOutlineProvider;
import android.widget.Button;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.TextView;

/**
 * A full-screen page announcing Feurstagram's new Instagram account, @feurapps:
 * the previous one, @feurstagram_off, was banned on December 4, 2026. It says
 * plainly that only Feurstagram's own account is concerned, not the user's.
 *
 * Back does nothing: the page closes only through its two buttons at the bottom,
 * "Close" and "Follow @feurapps". Until one of them has been pressed it opens on
 * every launch, after an update as well as after a fresh install. The press is
 * stored before the profile opens, so the deep link stopping this activity
 * cannot lose it.
 *
 * "Close" continues the launch sequence (Quoicouview, "What's new").
 * "Follow" ends it for this run: the profile is now on screen, and the next card
 * would land on top of it. Those cards come at the next launch instead.
 *
 * The profile opens inside this very app (the signature-check bypass makes
 * Instagram accept its own deep links), falling back to any handler — a browser
 * — if that fails.
 */
public final class NewAccountPage {

    private static final String PROFILE_URL = "https://www.instagram.com/feurapps/";

    /**
     * Let the activity finish settling before a window goes on top of it: the tab
     * bar hook runs while the activity is still being laid out.
     */
    private static final long SHOW_DELAY_MS = 800L;

    private static boolean checked;

    private NewAccountPage() {}

    /**
     * Open the page if it has not been closed with a button yet; otherwise run
     * {@code then} straight away. {@code then} also runs after "Close" and when
     * the page cannot be put on screen, never after "Follow". Runs at most once
     * per process.
     */
    public static void maybeShow(final Context context, final Runnable then) {
        if (context == null || checked) return;
        checked = true;
        if (Config.isNewAccountPageDone()) {
            then.run();
            return;
        }
        new Handler(Looper.getMainLooper()).postDelayed(() -> {
            if (!show(context, then)) then.run();
        }, SHOW_DELAY_MS);
    }

    /** Build and show the page. Returns false if it could not be put on screen. */
    private static boolean show(final Context context, final Runnable then) {
        try {
            if (context instanceof Activity) {
                Activity activity = (Activity) context;
                if (activity.isFinishing() || activity.isDestroyed()) return false;
            }

            Settings.Page page = Settings.newPage(context);

            ImageView icon = appIcon(context);
            if (icon != null) {
                int size = Settings.dp(context, 64);
                LinearLayout.LayoutParams iconLp = new LinearLayout.LayoutParams(size, size);
                iconLp.setMargins(0, Settings.dp(context, 8), 0, Settings.dp(context, 16));
                page.header.addView(icon, iconLp);
            }
            Settings.addPageTitle(page, "New Instagram account",
                    "Feurstagram's announcements now go to @feurapps.");

            String[][] sections = {
                    {"What happened",
                            "On December 4, 2026, Instagram banned @feurstagram_off, the account "
                                    + "Feurstagram used for its announcements."},
                    {"Your account",
                            "Only Feurstagram's own account was banned. Nothing changes for your "
                                    + "Instagram account or for the app, and your settings stay as they are."},
                    {"On @feurapps",
                            "A story for each new Feurstagram version: new features, fixes and the "
                                    + "Instagram version it is built on. If you followed @feurstagram_off, "
                                    + "follow @feurapps to keep getting them."},
                    {"Updates",
                            "Feurstagram still checks GitHub for a new version when it starts, "
                                    + "and the Discord server is unchanged."},
            };
            for (int i = 0; i < sections.length; i++) {
                page.content.addView(section(context, sections[i][0], sections[i][1],
                        i == 0, i == sections.length - 1));
            }

            final Dialog dialog = Settings.newPageDialog(context, page.root);
            // The buttons are the only way out: Back does nothing.
            dialog.setCancelable(false);
            dialog.setCanceledOnTouchOutside(false);

            Button close = Settings.makeButton(context, "Close", 0, Settings.ON_SURFACE, false);
            close.setBackground(Settings.outlined(context, Settings.OUTLINE_VARIANT));
            close.setOnClickListener(v -> {
                Config.setNewAccountPageDone();
                dialog.dismiss();
                then.run();
            });
            page.addAction(close);

            Button follow = Settings.makeButton(context, "Follow @feurapps",
                    Settings.PRIMARY, Settings.ON_PRIMARY, true);
            follow.setOnClickListener(v -> {
                Config.setNewAccountPageDone();
                dialog.dismiss();
                openProfile(context);
            });
            page.addAction(follow);

            dialog.show();
            return true;
        } catch (Throwable t) {
            return false;
        }
    }

    /** One block of a connected group: rounded outside, nearly square at the joints. */
    private static View section(Context context, String heading, String text, boolean first, boolean last) {
        LinearLayout block = new LinearLayout(context);
        block.setOrientation(LinearLayout.VERTICAL);
        float top = first ? 24f : 4f;
        float bottom = last ? 24f : 4f;
        block.setBackground(Settings.roundedRect(Settings.SURFACE_CONTAINER, context, top, top, bottom, bottom));
        int pad = Settings.dp(context, 20);
        block.setPadding(pad, Settings.dp(context, 16), pad, Settings.dp(context, 18));

        TextView title = new TextView(context);
        title.setText(heading);
        title.setTextSize(TypedValue.COMPLEX_UNIT_SP, 16f);
        title.setTextColor(Settings.ON_SURFACE);
        title.setTypeface(Settings.titleTypeface(context));
        block.addView(title);

        TextView body = new TextView(context);
        body.setText(text);
        Settings.body(body);
        body.setPadding(0, Settings.dp(context, 4), 0, 0);
        block.addView(body);

        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        lp.setMargins(0, Settings.dp(context, first ? 20 : 3), 0, 0);
        block.setLayoutParams(lp);
        return block;
    }

    /** The app's own launcher icon, clipped to a circle like a profile picture. */
    private static ImageView appIcon(Context context) {
        try {
            Drawable drawable = context.getPackageManager().getApplicationIcon(context.getApplicationInfo());
            ImageView view = new ImageView(context);
            view.setImageDrawable(drawable);
            view.setScaleType(ImageView.ScaleType.CENTER_CROP);
            view.setOutlineProvider(new ViewOutlineProvider() {
                @Override
                public void getOutline(View v, Outline outline) {
                    outline.setOval(0, 0, v.getWidth(), v.getHeight());
                }
            });
            view.setClipToOutline(true);
            return view;
        } catch (Throwable t) {
            return null;
        }
    }

    private static void openProfile(Context context) {
        Uri uri = Uri.parse(PROFILE_URL);
        try {
            Intent intent = new Intent(Intent.ACTION_VIEW, uri);
            intent.setPackage(context.getPackageName());
            if (!(context instanceof Activity)) intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
            context.startActivity(intent);
            return;
        } catch (Throwable ignored) {
            // No handler inside this package: fall through to any app that can.
        }
        try {
            Intent intent = new Intent(Intent.ACTION_VIEW, uri);
            intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
            context.startActivity(intent);
        } catch (Throwable ignored) {
        }
    }
}
