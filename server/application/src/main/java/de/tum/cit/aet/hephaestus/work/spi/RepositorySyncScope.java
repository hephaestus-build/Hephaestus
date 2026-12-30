package de.tum.cit.aet.hephaestus.work.spi;

import de.tum.cit.aet.hephaestus.accounts.identity.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.connections.connection.ActiveConnection;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionFencingToken;
import de.tum.cit.aet.hephaestus.work.spi.RepositoryReadersProvider.ReaderListing;
import de.tum.cit.aet.hephaestus.work.spi.RepositoryReadersProvider.ReadersRead;
import de.tum.cit.aet.hephaestus.work.spi.RepositoryReadersProvider.RepositoryReads;
import de.tum.cit.aet.hephaestus.work.workspace.RepositoryToMonitor;
import de.tum.cit.aet.hephaestus.workspaces.spi.SyncedWorkspaces.SyncedWorkspace;
import java.time.Duration;
import java.time.Instant;
import java.util.Collection;
import java.util.List;
import java.util.Optional;
import org.jspecify.annotations.Nullable;

/**
 * The sync scope of each workspace: which monitored repositories a sync reads, and the sync state that Work
 * stores for the workspace and its monitors. The module that syncs implements its own provider over this port and adds
 * the credentials, which this port never returns. A returned monitor is for reading in the caller's
 * transaction.
 */
public interface RepositorySyncScope {

    record SourceScope(SyncedWorkspace workspace, ActiveConnection source) {}

    /** Resolve the job's source, or the only active source of this kind outside a job. */
    Optional<ActiveConnection> source(long workspaceId, IntegrationKind kind);

    boolean activeForSync(long workspaceId, IntegrationKind kind);

    Optional<RepositoryToMonitor> monitor(Long monitorId);

    Optional<SyncedWorkspace> workspace(Long workspaceId);

    /** One entry per eligible connection of the requested kind. */
    List<SourceScope> syncScopes(IntegrationKind kind);

    Optional<SourceScope> syncScope(long workspaceId, IntegrationKind kind, @Nullable Long connectionId);

    List<RepositoryToMonitor> allowedMonitors(SourceScope scope);

    void recordSynced(Long monitorId, SyncedPart part, Instant syncedAt);

    /** When the sync last read the parts that belong to the whole account of the workspace. */
    WorkspaceSyncStates.Times scopeTimes(Long workspaceId, ConnectionFencingToken source);

    void recordScopeSynced(Long workspaceId, ConnectionFencingToken source, SyncedPart part, Instant syncedAt);

    void recordTeamsSynced(Long workspaceId, ConnectionFencingToken source, Instant syncedAt);

    void recordSyncError(Long monitorId, ErrorPass pass, @Nullable String error);

    void recordBackfillState(
            Long monitorId,
            MonitoredWork work,
            @Nullable Integer highWaterMark,
            @Nullable Integer checkpoint,
            @Nullable Instant lastRunAt);

    /** Whether the completed backfill restarted. */
    boolean restartCompletedBackfill(
            long workspaceId, Long monitorId, int providerCount, long storedCount, boolean repairIncompleteCoverage);

    void recordRecentWindow(
            Long monitorId, MonitoredWork work, @Nullable String resumeCursor, @Nullable Instant startedAt);

    void recordSyncCursor(Long monitorId, MonitoredWork work, @Nullable String cursor);

    void removeMonitor(Long monitorId);

    boolean mergeMonitors(Long keptMonitorId, Long duplicateMonitorId);

    void reconcileMonitorIdentity(
            Long monitorId, @Nullable Long resolvedNativeId, @Nullable String resolvedNameWithOwner);

    void reconcileMonitorsOfRepository(long providerId, @Nullable Long nativeId, @Nullable String newNameWithOwner);

    boolean deferUnavailableRepository(Long workspaceId, Long monitorId);

    boolean isRepositoryUnavailable(Long workspaceId, Long monitorId);

    void retryUnavailableRepository(Long workspaceId, Long monitorId);

    void recheckUnavailableRepositories(Long workspaceId);

    ReadersRead beginReadersProof(Long workspaceId, Long monitorId, long repositoryNativeId, long providerId);

    RepositoryReads beginRepositoryReads(Long workspaceId, long providerId, long connectionId);

    void recordRepositoryLoss(ReadersRead read);

    boolean readersListingDue(Long workspaceId, Long monitorId, Instant now, Duration renewAfter);

    void recordRepositoryReaders(ReadersRead read, ReaderListing listing);

    /**
     * The provider reported that it removed the person with {@code readerNativeId} from the repositories with these
     * native ids: as a collaborator, from a team or from the organization. Every monitor of them on {@code providerId}
     * drops the person and moves its generation on, also when the mirror held no row for the person, so a listing
     * that began before the removal cannot name the person again. The answer only narrows, so it applies whatever the
     * order of answers.
     */
    void recordReaderRemoved(long providerId, long readerNativeId, Collection<Long> repositoryNativeIds);

    /**
     * The provider removed access that some readers may have had to the repository with this native id, such as a
     * team's, and the mirror cannot show whom it reached. Every monitor of it on {@code providerId} stops trusting its
     * listing until the next one: a listing that began before the event cannot apply.
     */
    void recordRepositoryReadersStale(long providerId, long repositoryNativeId);

    /** A part of a sync that stores when it last ran: the first six on a monitor, the other three on the workspace. */
    enum SyncedPart {
        LABELS,
        MILESTONES,
        ISSUES,
        PULL_REQUESTS,
        COLLABORATORS,
        FULL_REPOSITORY,
        ISSUE_TYPES,
        ISSUE_DEPENDENCIES,
        SUB_ISSUES,
    }

    enum ErrorPass {
        RECENT,
        HISTORICAL_BACKFILL,
    }

    enum MonitoredWork {
        ISSUE,
        PULL_REQUEST,
    }
}
