package de.tum.cit.aet.hephaestus.context.sync;

/** What initiated a {@link SyncJob} — drives the "triggered by" column in job history UI. */
public enum SyncJobTrigger {
    /** Periodic cron/scheduler tick (a scope-level fan-out, not the 60s micro-slice). */
    SCHEDULED,
    /** Workspace admin clicked "Sync now" / "Backfill" in the UI. */
    MANUAL,
    /** The access of a connection began or came back after a gap. */
    LIFECYCLE,
    /**
     * Hephaestus asked for the sources that wait: one was added, or an earlier job did not finish it. Such a job reads
     * only these, so it never counts as a read of the whole connection.
     */
    SYSTEM,
}
