package com.feurstagram.extension;

import java.io.File;

/**
 * "Block telemetry" (on by default): Instagram's usage analytics.
 *
 * <p>Instagram writes each event to a queue on disk ({@code app_analytics/}), then
 * uploads the queue in batches and deletes what the server took. Cancelling the
 * uploads alone left every event in that queue: it grew to several GB and its
 * worker thread read it over and over, draining the battery in the background
 * (issues #204 and #234). So events are dropped where they enter the queue, and
 * whatever an earlier version left there is deleted before the queue is opened.
 * The uploads stay cancelled for what does not go through the queue.
 */
public final class Telemetry {

    private Telemetry() {}

    /**
     * Analytics sinks. Only batches of client events and the ad-measurement script:
     * login, two-factor, integrity and security checks, configuration and every
     * content request keep going, and read receipts and story views are left to
     * ghost mode. Event batches go to {@code <host>/pigeon_nest} or
     * {@code <host>/logging_client_events} (graph.instagram.com, graph.facebook.com).
     */
    private static final String[] SINKS = {
            "/pigeon_nest",
            "/logging_client_events",
            // Which experiment flags the app read, uploaded as its own log.
            "/launcher/mobileconfiglogging/",
            // Impressions of the activity feed's rows.
            "/news/log/",
            // Meta's ad-measurement pixel, injected into pages of the in-app browser.
            "/fbevents.js",
    };

    static boolean isSink(String path) {
        if (path == null) return false;
        for (String sink : SINKS) {
            if (path.contains(sink)) return true;
        }
        return false;
    }

    /** Called in place of each write to the event queue: true drops the event. */
    public static boolean dropsEvents() {
        try {
            return Config.isTelemetryBlocked();
        } catch (Throwable t) {
            return false;
        }
    }

    /**
     * Called with the event queue's folder just before the queue is opened. Nothing
     * in it will ever be uploaded while telemetry is blocked, so it is emptied.
     */
    public static void onQueueFolder(String path) {
        try {
            if (path == null || !dropsEvents()) return;
            File folder = new File(path);
            // Only ever Instagram's own analytics folder, whatever path comes in.
            File parent = folder.getParentFile();
            if (parent == null || !parent.getName().contains("analytics")) return;
            CacheCleaner.deleteContents(folder);
        } catch (Throwable t) {
            Failures.report("analytics queue clean-up", t);
        }
    }
}
