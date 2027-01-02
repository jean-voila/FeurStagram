package com.feurstagram.extension;

import java.net.URI;
import java.util.HashMap;
import java.util.Iterator;
import java.util.Map;

/**
 * A reel opened on its own (a link, a share in a story or a DM).
 *
 * <p>The reel viewer opened on one reel asks for that reel ({@code /clips/items/}
 * with its id) and, at the same time, for the reels to scroll to after it
 * ({@code /clips/discover/stream/}). With Reels blocked the second one comes back
 * empty, and after a cache wipe it can land first: the viewer then has nothing at
 * all to show and fails ("Something went wrong", issue #184), while a second tap
 * works from the cache. So an emptied stream waits for the opened reel's own
 * request to finish first, never longer than {@link #WAIT_MS}.
 */
final class OpenedReels {

    private static final long WAIT_MS = 2500L;
    /** How long a started request counts as in flight if its end is never seen. */
    private static final long STALE_MS = 6000L;
    private static final Map<URI, Long> IN_FLIGHT = new HashMap<>();

    private OpenedReels() {}

    /** The request for the opened reel itself. */
    static boolean isReel(URI uri) {
        String path = uri == null ? null : uri.getPath();
        String query = uri == null ? null : uri.getRawQuery();
        return path != null && path.contains("/clips/items/") && query != null && query.contains("clips_media_ids");
    }

    /** The request for the reels that follow it. */
    static boolean isChaining(URI uri) {
        return uri != null && uri.getPath() != null && uri.getPath().contains("/clips/discover/stream/");
    }

    static void started(URI uri) {
        synchronized (IN_FLIGHT) {
            IN_FLIGHT.put(uri, System.currentTimeMillis());
        }
    }

    static void done(URI uri) {
        synchronized (IN_FLIGHT) {
            if (IN_FLIGHT.remove(uri) != null) IN_FLIGHT.notifyAll();
        }
    }

    /** Wait (bounded) until no opened-reel request is in flight. */
    static void await() {
        long deadline = System.currentTimeMillis() + WAIT_MS;
        synchronized (IN_FLIGHT) {
            while (true) {
                long now = System.currentTimeMillis();
                Iterator<Long> started = IN_FLIGHT.values().iterator();
                while (started.hasNext()) {
                    if (now - started.next() > STALE_MS) started.remove();
                }
                if (IN_FLIGHT.isEmpty() || now >= deadline) return;
                try {
                    IN_FLIGHT.wait(deadline - now);
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                    return;
                }
            }
        }
    }
}
