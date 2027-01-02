package com.feurstagram.extension;

import android.util.Log;

import java.util.ArrayList;
import java.util.List;

/**
 * Reels among search and hashtag results. With Reels blocked, they are left out of
 * the grid before it is laid out; accounts, photos and posts stay.
 */
public final class SearchResults {

    private SearchResults() {}

    /** The server's {@code product_type} of a result's media, or null. Body written by the patch. */
    static String productType(Object result) {
        return null;
    }

    /** Called with each list of media read from a results page. */
    public static List<?> withoutReels(List<?> results) {
        try {
            if (results == null || !Config.isReelsBlocked()) return results;
            List<Object> kept = new ArrayList<>(results.size());
            for (Object result : results) {
                if (!"clips".equals(productType(result))) kept.add(result);
            }
            if (DebugBridge.isNetworkTraceEnabled()) {
                Log.i("FeurSearch", "kept " + kept.size() + " of " + results.size());
            }
            return kept.size() == results.size() ? results : kept;
        } catch (Throwable t) {
            Failures.report("search results", t);
            return results;
        }
    }
}
