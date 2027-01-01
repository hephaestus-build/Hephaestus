package de.tum.cit.aet.hephaestus.context.sync.metrics;

public final class SyncMetrics {

    /** How long the oldest sync job that a server can take now has waited; 0 when none waits. */
    public static final String INTEGRATION_SYNC_OLDEST_WAITING_SECONDS = "integration.sync.oldest.waiting.seconds";

    private SyncMetrics() {}
}
