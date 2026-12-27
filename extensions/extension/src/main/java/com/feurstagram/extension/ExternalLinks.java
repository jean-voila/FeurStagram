package com.feurstagram.extension;

import android.content.Context;
import android.content.Intent;
import android.net.Uri;

import java.net.URLDecoder;
import java.util.Locale;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Hands links to Android instead of Instagram's in-app browser, so they open in the
 * app registered for them (YouTube, Spotify, ...) or in the default browser.
 *
 * <p>Off by default, under Privacy. Not a surface: the permanent lock ignores it.
 */
public final class ExternalLinks {

    private static final Pattern HTTP_HOST =
            Pattern.compile("^https?://(?:[^/?#@]*@)?([^/?#:]+)", Pattern.CASE_INSENSITIVE);

    private static final Pattern REDIRECT_TARGET = Pattern.compile("[?&]u=([^&#]+)");

    private ExternalLinks() {}

    /** Whether {@code url} was opened outside Instagram. False leaves it to the in-app browser. */
    public static boolean open(String url) {
        try {
            if (!Config.isExternalLinksEnabled()) return false;
            String target = externalTarget(url);
            Context context = Config.getAppContext();
            if (target == null || context == null) return false;
            Intent intent = new Intent(Intent.ACTION_VIEW, Uri.parse(target))
                    .addCategory(Intent.CATEGORY_BROWSABLE)
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
            context.startActivity(intent);
            return true;
        } catch (Throwable t) {
            // No app takes the link, for example: Instagram's browser still can.
            return false;
        }
    }

    /**
     * The address to open outside Instagram, without Meta's click-tracking redirect
     * ({@code l.instagram.com/?u=...}), or null for a page that has to stay inside.
     */
    static String externalTarget(String url) {
        String target = url;
        String host = host(target);
        if (isRedirect(host)) {
            Matcher matcher = REDIRECT_TARGET.matcher(target);
            if (matcher.find()) {
                try {
                    target = URLDecoder.decode(matcher.group(1), "UTF-8");
                } catch (Exception e) {
                    return null;
                }
                host = host(target);
            }
        }
        return host == null || staysInside(host) ? null : target;
    }

    /** Lower-case host of an http(s) address, or null for anything else. */
    private static String host(String url) {
        if (url == null) return null;
        Matcher matcher = HTTP_HOST.matcher(url);
        return matcher.find() ? matcher.group(1).toLowerCase(Locale.ROOT) : null;
    }

    private static boolean isRedirect(String host) {
        return "l.instagram.com".equals(host) || "l.facebook.com".equals(host) || "lm.facebook.com".equals(host);
    }

    /** Instagram's own pages (help, security checks, Accounts Center) rely on the app's session. */
    private static boolean staysInside(String host) {
        return "instagram.com".equals(host) || host.endsWith(".instagram.com")
                || "accountscenter.facebook.com".equals(host) || "accountscenter.meta.com".equals(host);
    }
}
