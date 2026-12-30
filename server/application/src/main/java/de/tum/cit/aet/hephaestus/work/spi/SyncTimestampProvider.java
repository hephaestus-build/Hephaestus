package de.tum.cit.aet.hephaestus.work.spi;

import de.tum.cit.aet.hephaestus.accounts.identity.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionFencingToken;
import de.tum.cit.aet.hephaestus.work.spi.SyncTargetProvider.SyncMetadata;
import de.tum.cit.aet.hephaestus.work.spi.SyncTargetProvider.SyncType;
import java.time.Instant;
import java.util.Optional;
import org.jspecify.annotations.Nullable;

/**
 * Provides sync timestamp operations for the work.scm ETL engine.
 * <p>
 * This interface handles scope-level sync timestamps, including:
 * <ul>
 *   <li>Issue types, issue dependencies, and sub-issues sync timestamps</li>
 *   <li>The team sync timestamp</li>
 * </ul>
 * <p>
 * Extracted from {@link SyncTargetProvider} to comply with the Interface Segregation Principle.
 * Services that only need timestamp operations should depend on this interface.
 *
 * @see SyncTargetProvider for repository-level sync operations
 * @see BackfillStateProvider for backfill tracking operations
 */
public interface SyncTimestampProvider {
    /** Take this before the listing and return it with the result. */
    ConnectionFencingToken beginListing(long workspaceId, IntegrationKind kind);

    /**
     * Gets the sync metadata for a scope (issue types, dependencies, sub-issues).
     *
     * @param scopeId the scope ID
     * @param source the grant that starts the read
     * @return the sync metadata, or empty if scope not found
     */
    Optional<SyncMetadata> getSyncMetadata(Long scopeId, ConnectionFencingToken source);

    /**
     * Updates the sync timestamp for scope-level sync operations.
     *
     * @param scopeId  the scope ID
     * @param source the grant that started the listing
     * @param syncType the type of sync (ISSUE_TYPES, ISSUE_DEPENDENCIES, SUB_ISSUES)
     * @param syncedAt the timestamp of the sync
     */
    void updateScopeSyncTimestamp(Long scopeId, ConnectionFencingToken source, SyncType syncType, Instant syncedAt);

    /**
     * Updates the teams sync timestamp for a scope.
     *
     * @param scopeId  the scope ID
     * @param source the grant that started the listing
     * @param syncedAt the timestamp of the sync
     */
    void updateTeamsSyncTimestamp(Long scopeId, ConnectionFencingToken source, Instant syncedAt);

    /**
     * Opens, moves or closes the recent sync window of one sync target and kind.
     *
     * @param syncTargetId the sync target ID
     * @param kind         issues or pull requests
     * @param window       the open window, or null to close it
     */
    void updateRecentWindow(Long syncTargetId, SyncCursorKind kind, SyncTargetProvider.@Nullable RecentWindow window);
}
