package de.tum.cit.aet.hephaestus.work.spi;

import de.tum.cit.aet.hephaestus.accounts.identity.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.connections.integrations.SyncExecutionHandle;
import de.tum.cit.aet.hephaestus.connections.integrations.WorkspaceConnectionRef;
import de.tum.cit.aet.hephaestus.work.sync.SyncJobType;

/**
 * Per-kind sync execution body. Implementations should check
 * {@link SyncExecutionHandle#isCancellationRequested()} between work units and exit early when set.
 */
public interface IntegrationSyncRunner {
    IntegrationKind kind();

    /** Reads the whole connection. */
    void reconcile(WorkspaceConnectionRef ref, SyncExecutionHandle handle);

    /** The cron of the full read, or "-" when scheduled reads are off. */
    String schedule();

    /** Whether a source of the connection waits for a read and did not fail in the last one. */
    default boolean sourcesWait(long workspaceId, long connectionId) {
        return false;
    }

    /** The read that an administrator's workspace resume requests. */
    default SyncJobType resumeType() {
        return SyncJobType.RECONCILIATION;
    }

    /** The body for a job that reads only the sources that wait. */
    default void readWaiting(WorkspaceConnectionRef ref, SyncExecutionHandle handle) {
        throw new UnsupportedOperationException("kind=" + kind() + " has no sources that wait");
    }

    /** Whether this integration supports an explicit, separately-triggerable backfill pass. */
    default boolean supportsBackfill() {
        return false;
    }

    /**
     * Historical backfill body for {@code BACKFILL} jobs. Only called when {@link #supportsBackfill()}
     * returns {@code true}; the default throws so a misconfigured manifest fails loudly instead of
     * silently no-op'ing.
     */
    default void backfill(WorkspaceConnectionRef ref, SyncExecutionHandle handle) {
        throw new UnsupportedOperationException("kind=" + kind() + " does not support backfill");
    }
}
