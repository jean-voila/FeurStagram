package com.feurstagram.extension;

import android.content.Context;
import android.content.pm.PackageManager;
import android.util.Log;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.regex.Pattern;

/**
 * "Instagram popups": its toasts, and the screens that keep asking for a permission
 * already denied. Toasts are dropped from Instagram's own Toast subclass (the
 * rounded pill) right before it reaches the window manager.
 *
 * Blocking a surface makes Instagram see a failed request, and it answers with a
 * popup ("Couldn't refresh feed", "Impossible d'actualiser le fil", ...) every
 * single time. Those are pure noise in a mod whose whole point is that the
 * surface stays empty, so they are dropped by default.
 *
 * Every popup goes, not just the error ones: telling them apart would mean
 * matching the text, and Instagram's user-facing strings are neither in the APK
 * resources nor exhaustively in its bundled language packs (those are ~1400-entry
 * bootstrap packs; the real ones are downloaded at runtime, per locale). Any
 * keyword list would therefore be a guess that silently misses whole languages,
 * so the choice is deliberately dumb and complete instead.
 */
public final class Popups {

    private Popups() {}

    /**
     * Hook: true drops the popup (Instagram's {@code show()} returns before
     * touching the window). Anything unexpected shows it, so a change in
     * Instagram's toast internals can never hide a working popup path.
     */
    public static boolean shouldSuppress() {
        try {
            return Config.arePopupsHidden();
        } catch (Throwable t) {
            return false;
        }
    }

    private static final String CONTACTS = "android.permission.READ_CONTACTS";
    private static final String LOCATION = "android.permission.ACCESS_FINE_LOCATION";
    private static final String COARSE_LOCATION = "android.permission.ACCESS_COARSE_LOCATION";

    /** Suppress permission nags only while access is denied in Android settings. */
    public static boolean shouldSuppressPermission(String permission) {
        try {
            return shouldSuppress() && isDenied(permission);
        } catch (Throwable t) {
            Failures.report("permission prompt", t);
            return false;
        }
    }

    private static boolean isDenied(String permission) {
        Context context = Config.getAppContext();
        if (context == null || isGranted(context, permission)) return false;
        // Approximate location is an answer too.
        return !LOCATION.equals(permission) || !isGranted(context, COARSE_LOCATION);
    }

    private static boolean isGranted(Context context, String permission) {
        return context.checkSelfPermission(permission) == PackageManager.PERMISSION_GRANTED;
    }

    /**
     * Where the server puts the "set up on a new device" pages, LOGIN_INTERSTITIAL: the
     * contacts one and the location one ({@code bloks.ig.ndx.ci} and {@code .ls}). Such
     * a promotion names no page; Instagram asks the server for it once it is picked.
     */
    private static final int SETUP_SURFACE = 11483;

    /** What a promotion asking for the address book mentions on any other surface. */
    private static final Pattern CONTACTS_PROMOTION = Pattern.compile(
            "contacts?_import|import_contacts|contacts?_permission|read_contacts|address_book");

    /** The same for the location. */
    private static final Pattern LOCATION_PROMOTION = Pattern.compile(
            "location_permission|location_services?|access_fine_location|precise_location");

    /** The same for Meta's AI. */
    private static final Pattern AI_PROMOTION = Pattern.compile("\\bmuse\\b|\\bmeta[ _]?ai\\b");

    /** A promotion as Instagram's own JSON. Body written by the patch. */
    static String promotionJson(Object promotion) {
        return "";
    }

    /** The server's number for the surface a promotion is for. Body written by the patch. */
    static int promotionSurface(Object promotion) {
        return 0;
    }

    /**
     * Called with the promotions the server sent for a page ("quick promotions":
     * screens and sheets opened over the app, cards in the feed, tooltips) before
     * Instagram picks the ones to show. The server sends them again whatever was
     * answered before, on any page. Left out: the setup pages and whatever else asks for
     * the contacts or the location while Android denies that access (issues #232 and
     * #236), and with the
     * AI block on, the ones for Meta's AI. The rest stays: the same channel can carry
     * screens that matter to the account.
     */
    public static List<?> wantedPromotions(List<?> promotions) {
        try {
            if (promotions == null || promotions.isEmpty()) return promotions;
            List<Object> wanted = new ArrayList<>(promotions.size());
            for (Object promotion : promotions) {
                String json = promotionJson(promotion);
                int surface = promotionSurface(promotion);
                boolean keep = isWanted(surface, json.toLowerCase(Locale.ROOT));
                if (DebugBridge.isNetworkTraceEnabled()) {
                    Log.i("FeurPopup", (keep ? "keep " : "drop ") + surface + " " + json.substring(0, Math.min(3500, json.length())));
                }
                if (keep) wanted.add(promotion);
            }
            return wanted.size() == promotions.size() ? promotions : wanted;
        } catch (Throwable t) {
            Failures.report("promotions", t);
            return promotions;
        }
    }

    private static boolean isWanted(int surface, String json) {
        if (Config.isAiBlocked() && AI_PROMOTION.matcher(json).find()) return false;
        if (!shouldSuppress()) return true;
        boolean contacts = isDenied(CONTACTS);
        boolean location = isDenied(LOCATION);
        if (surface == SETUP_SURFACE) return !contacts && !location;
        return !(contacts && CONTACTS_PROMOTION.matcher(json).find())
                && !(location && LOCATION_PROMOTION.matcher(json).find());
    }
}
