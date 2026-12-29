package de.tum.cit.aet.hephaestus.work.spi;

import de.tum.cit.aet.hephaestus.accounts.identity.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.connections.provider.WorkspaceConnectionRef;
import de.tum.cit.aet.hephaestus.work.sync.SyncJobType;
import java.util.Optional;

/**
 * Per-kind sync execution body. Implementations should check
 * {@link SyncExecutionHandle#isCancellationRequested()} between work units and exit early when set.
 */
public interface IntegrationSyncRunner {
    IntegrationKind kind();

    /**
     * The body for both {@code INITIAL} and {@code RECONCILIATION} jobs.
     *
     * <p>{@code type} is passed rather than inferred because the two passes are not the same work:
     * {@code RECONCILIATION} additionally repairs drift that upserts cannot see (upstream deletions),
     * which would be actively wrong on {@code INITIAL} — a mirror mid-population has nothing stale,
     * and everything not yet fetched would read as deleted. Integrations with nothing type-specific
     * to do ignore the parameter, and the shared body stays shared.
     *
     * @param type the job type being executed; never {@code BACKFILL} (that dispatches to
     *             {@link #backfill})
     */
    void reconcile(WorkspaceConnectionRef ref, SyncExecutionHandle handle, SyncJobType type);

    /**
     * The cron of the full read. A tool that names one has stored jobs that any server takes and continues
     * ({@code SyncRuns}). Empty means that a scheduler of the tool still starts and runs its jobs.
     */
    default Optional<String> schedule() {
        return Optional.empty();
    }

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
