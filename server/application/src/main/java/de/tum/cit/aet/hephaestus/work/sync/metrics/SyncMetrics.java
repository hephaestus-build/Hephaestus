package de.tum.cit.aet.hephaestus.work.sync.metrics;

public final class SyncMetrics {

    public static final String INTEGRATION_SYNC_PUSH_MESSAGES = "integration.sync.push.messages";
    public static final String INTEGRATION_SYNC_SSE_EVENTS = "integration.sync.sse.events";
    public static final String INTEGRATION_SYNC_SSE_SUBSCRIBERS = "integration.sync.sse.subscribers";
    public static final String INTEGRATION_SYNC_SSE_SUBSCRIPTIONS = "integration.sync.sse.subscriptions";

    /** How long the oldest sync job that a server can take now has waited; 0 when none waits. */
    public static final String INTEGRATION_SYNC_OLDEST_WAITING_SECONDS = "integration.sync.oldest.waiting.seconds";

    private SyncMetrics() {}
}
