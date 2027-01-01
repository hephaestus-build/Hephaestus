package de.tum.cit.aet.hephaestus.context.entities.items.spi;

import de.tum.cit.aet.hephaestus.context.queries.workspace.SyncTargetProvider.RecentWindow;
import de.tum.cit.aet.hephaestus.context.queries.workspace.SyncTargetProvider.SyncPass;
import de.tum.cit.aet.hephaestus.context.queries.workspace.SyncTargetProvider.SyncType;
import java.time.Instant;
import org.jspecify.annotations.Nullable;

/** The part of {@link ToolSyncTargets} that stores how far the sync of a repository got. */
interface ToolSyncProgress {
    void recordRead(long syncTargetId, SyncType part, Instant readAt);

    /** Stores the error of this pass, or removes only that pass's error. */
    void recordError(long syncTargetId, SyncPass pass, @Nullable String error);

    /** Stores where the read of the recent changes goes on, or closes it with null. */
    void recordRecentWindow(long syncTargetId, SyncCursorKind kind, @Nullable RecentWindow window);

    /** Stores where the read of the older work goes on, or null when it is complete. */
    void recordCursor(long syncTargetId, SyncCursorKind kind, @Nullable String cursor);

    /** A value of null keeps what is stored. */
    void recordBackfill(
            long syncTargetId,
            SyncCursorKind kind,
            @Nullable Integer highWaterMark,
            @Nullable Integer checkpoint,
            @Nullable Instant lastRunAt);

    /**
     * Opens a complete backfill again. After a restart, a gap in the count of rows opens it only once more rows are stored
     * than the tool counted then. Coverage that is known to be incomplete always opens it.
     *
     * @return whether the workspace has the target and its backfill opened
     */
    boolean restartBackfill(
            long workspaceId, long syncTargetId, int providerCount, long storedCount, boolean incompleteCoverage);
}
