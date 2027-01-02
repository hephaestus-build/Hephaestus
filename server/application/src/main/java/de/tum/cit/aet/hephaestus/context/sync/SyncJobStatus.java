package de.tum.cit.aet.hephaestus.context.sync;

import java.util.Set;

/** Lifecycle status of a {@link SyncJob}. */
public enum SyncJobStatus {
    /**
     * A request that no server runs now. With a start time, the job waits to continue: its server stopped, or its
     * workspace paused.
     */
    PENDING,
    /** Runner body is executing; the job holds the one-active-slot per connection. */
    RUNNING,
    /** Completed with no known issues. */
    SUCCEEDED,
    /** Completed, but a secondary phase failed or reported warnings. */
    SUCCEEDED_WITH_WARNINGS,
    /** The runner body threw, or no server could keep the job running (no heartbeat). */
    FAILED,
    /**
     * The runner observed {@code cancelRequested} and exited early, the connection ended, or the job never started.
     * An end closes the job at once, so its runner can still be stopping.
     */
    CANCELLED;

    /** The job still occupies the one-active-slot for its connection. */
    public static final Set<SyncJobStatus> ACTIVE = Set.of(PENDING, RUNNING);

    /** The job has finished one way or another. */
    public static final Set<SyncJobStatus> TERMINAL = Set.of(SUCCEEDED, SUCCEEDED_WITH_WARNINGS, FAILED, CANCELLED);

    /** Terminal AND successful (used for {@code lastSuccessfulSyncAt}). */
    public static final Set<SyncJobStatus> SUCCESSFUL = Set.of(SUCCEEDED, SUCCEEDED_WITH_WARNINGS);

    public boolean isTerminal() {
        return TERMINAL.contains(this);
    }
}
