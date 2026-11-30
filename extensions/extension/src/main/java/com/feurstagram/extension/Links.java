package com.feurstagram.extension;

import java.util.Arrays;
import java.util.HashSet;
import java.util.Locale;
import java.util.Set;

/**
 * "Strip link tracking" (Privacy, off by default): removes the tracking tags
 * Instagram appends to the links it hands out, before they reach the clipboard
 * or another app.
 *
 * <p>Instagram's share links are ordinary URLs: a post, Reel or profile link is
 * the canonical {@code instagram.com} address followed by query parameters such
 * as {@code igsh} or {@code utm_source}. A few parameters select what the link
 * opens ({@code img_index} for a carousel slide, {@code comment_id} for one
 * comment); everything else is analytics. On an Instagram host only those
 * functional parameters are kept, which also removes tracking tags Instagram
 * has not invented yet. Links to any other host lose the common tracking tags
 * and keep the rest.
 *
 * <p>The split between the two policies matters: a shared Instagram link is
 * rebuilt from criteria we control, while an arbitrary third-party link may
 * need an unknown parameter to resolve, so it is only stripped of names that
 * are known to be tracking.
 */
public final class Links {

    private Links() {}

    /** Query parameters that change which piece of content an Instagram link opens. */
    private static final Set<String> FUNCTIONAL = new HashSet<>(Arrays.asList(
            "comment_id",
            "img_index",
            "open_comments",
            "story_media_id",
            "highlight_id",
            "media_id",
            "shortcode",
            "id"
    ));

    /**
     * Tracking parameters used on shared links. Instagram's own list, plus the
     * common advertising/analytics tags a link copied out of a bio or caption
     * can carry.
     */
    private static final Set<String> TRACKING = new HashSet<>(Arrays.asList(
            "igsh", "igsi", "igshid",
            "utm_source", "utm_medium", "utm_campaign", "utm_content", "utm_term", "utm_id",
            "fbclid", "gclid", "dclid", "msclkid", "twclid", "ttclid", "li_fat_id",
            "si", "stkn", "mdxt", "cplk", "obrf", "vrfl", "rpxt", "mibextid",
            "vero_id", "s_kwcid", "oly_enc_id", "oly_anon_id", "__s", "_hsenc", "_hsmi"
    ));

    /**
     * The URL Instagram is about to share, cleaned when the privacy option is on.
     * Called from Instagram's own share-link parsers, so it sees the URL before
     * the share sheet or the clipboard. Never throws: with an unreadable URL the
     * original string is returned unchanged.
     */
    public static String sanitize(String url) {
        try {
            return url == null || !Config.isShareTrackingStripped() ? url : clean(url);
        } catch (Throwable t) {
            return url;
        }
    }

    /** The cleaning itself, separated from the preference so it can be tested. */
    static String clean(String url) {
        if (url == null || url.isEmpty()) return url;

        int hash = url.indexOf('#');
        int query = url.indexOf('?');
        // A '#' before the '?' means the '?' belongs to the fragment, not the URL.
        if (query < 0 || (hash >= 0 && hash < query)) return url;

        int queryEnd = hash >= 0 ? hash : url.length();
        String base = url.substring(0, query);
        String rawQuery = url.substring(query + 1, queryEnd);
        String fragment = hash >= 0 ? url.substring(hash) : "";
        boolean instagram = isInstagram(host(url));

        StringBuilder kept = new StringBuilder();
        for (String parameter : rawQuery.split("&", -1)) {
            if (parameter.isEmpty()) continue;
            String name = parameter;
            int equals = parameter.indexOf('=');
            if (equals >= 0) name = parameter.substring(0, equals);
            String key = name.toLowerCase(Locale.ROOT);
            boolean keep = instagram ? FUNCTIONAL.contains(key) : !TRACKING.contains(key);
            if (!keep) continue;
            if (kept.length() > 0) kept.append('&');
            kept.append(parameter);
        }

        if (kept.length() == 0) return base + fragment;
        String cleaned = base + "?" + kept + fragment;
        return cleaned.equals(url) ? url : cleaned;
    }

    private static boolean isInstagram(String host) {
        return host.equals("instagram.com") || host.endsWith(".instagram.com");
    }

    /** The lower-case host of {@code url}, or an empty string when there is none. */
    private static String host(String url) {
        int start = url.indexOf("://");
        start = start < 0 ? 0 : start + 3;
        if (start == 0 && url.startsWith("//")) start = 2;

        int end = start;
        while (end < url.length() && "/?#".indexOf(url.charAt(end)) < 0) end++;
        String authority = url.substring(start, end);

        int at = authority.lastIndexOf('@');
        if (at >= 0) authority = authority.substring(at + 1);

        // IPv6 literals are bracketed; keep the address without the brackets.
        if (authority.startsWith("[")) {
            int close = authority.indexOf(']');
            return close > start ? authority.substring(1, close).toLowerCase(Locale.ROOT) : "";
        }
        int colon = authority.indexOf(':');
        if (colon >= 0) authority = authority.substring(0, colon);
        return authority.toLowerCase(Locale.ROOT);
    }
}
