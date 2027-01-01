package de.tum.cit.aet.hephaestus.context.sync.api;

/**
 * Derived connection health — never stored, computed on read by {@link SyncStatusService} from the
 * connection's {@code ConnectionState} plus its most recent job outcome and resource error count.
 */
public enum ConnectionHealth {
    /** ACTIVE with no known problems. */
    HEALTHY,
    /** ACTIVE but something needs attention (a connection problem, errored resources, a warnings-flagged job, vendor-side trouble). */
    DEGRADED,
    /** ACTIVE but the last job failed outright. */
    FAILED,
    /** No longer connected: nothing syncs. */
    DISCONNECTED,
}
