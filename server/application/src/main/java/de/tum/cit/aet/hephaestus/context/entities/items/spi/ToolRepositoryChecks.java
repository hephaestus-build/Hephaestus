package de.tum.cit.aet.hephaestus.context.entities.items.spi;

import java.time.Instant;

/** The part of {@link ToolSyncTargets} that says when a repository, which the tool did not show, is asked for again. */
interface ToolRepositoryChecks {
    /** Read from the database, also if this transaction read the row before. */
    boolean isUnavailable(long workspaceId, long syncTargetId);

    /** @return whether the check of this unavailable repository was due, and is now reserved for the caller */
    boolean reserveCheck(long workspaceId, long syncTargetId, Instant now, Instant reservedUntil);

    /** Makes the check of this repository due now. */
    void checkAgain(long workspaceId, long syncTargetId);

    /** Makes the checks of all unavailable repositories of the connection due now. */
    void checkAllAgain(long workspaceId, long connectionId);
}
