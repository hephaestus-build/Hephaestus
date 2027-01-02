package de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.repository;

import de.tum.cit.aet.hephaestus.context.entities.items.spi.RecentWindow;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.RepositoryReaders.ReadersRead;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.RepositoryReaders.RepositoryReads;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.SyncCursorKind;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.SyncPass;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.SyncTarget;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.SyncType;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.ToolSyncTargets;
import de.tum.cit.aet.hephaestus.platform.tenancy.OrganizationJobs;
import jakarta.persistence.EntityManager;
import jakarta.persistence.LockModeType;
import jakarta.persistence.PersistenceContext;
import java.time.Instant;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.function.Consumer;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/** What the sync stores about the connected repositories of GitHub. */
@Component
@RequiredArgsConstructor
class ConnectedRepositorySync implements ToolSyncTargets {
    private final ConnectedRepositoryRepository connected;
    private final RepositoryAccessRepository access;
    private final RepositoryObservationStore observations;

    @PersistenceContext
    private @Nullable EntityManager entityManager;

    @Override
    public Optional<SyncTarget> find(long syncTargetId) {
        return connected.findById(syncTargetId).map(ConnectedRepositorySync::target);
    }

    @Override
    @Transactional(propagation = Propagation.MANDATORY)
    public Optional<SyncTarget> lock(long syncTargetId) {
        var entities = Objects.requireNonNull(entityManager);
        entities.flush();
        var repository = entities.find(ConnectedRepository.class, syncTargetId, LockModeType.PESSIMISTIC_WRITE);
        if (repository == null) return Optional.empty();
        entities.refresh(repository);
        return Optional.of(target(repository));
    }

    @Override
    public List<SyncTarget> ofConnection(long workspaceId, long connectionId) {
        return connected.findByWorkspaceIdAndConnectionId(workspaceId, connectionId).stream()
                .map(ConnectedRepositorySync::target)
                .toList();
    }

    @Override
    public List<SyncTarget> ofRepository(long serverId, long nativeId) {
        return connected
                .activeInWorkspace(OrganizationJobs.currentWorkspace().orElseThrow(), serverId, nativeId)
                .stream()
                .map(ConnectedRepositorySync::target)
                .toList();
    }

    @Override
    @Transactional(propagation = Propagation.MANDATORY)
    public void recordRead(long syncTargetId, SyncType part, Instant readAt) {
        change(syncTargetId, repository -> {
            switch (part) {
                case LABELS -> repository.setLabelsSyncedAt(readAt);
                case MILESTONES -> repository.setMilestonesSyncedAt(readAt);
                case ISSUES -> repository.setIssuesSyncedAt(readAt);
                case PULL_REQUESTS -> repository.setPullRequestsSyncedAt(readAt);
                case COLLABORATORS -> repository.setCollaboratorsSyncedAt(readAt);
                case FULL_REPOSITORY -> repository.setRepositorySyncedAt(readAt);
            }
        });
    }

    @Override
    @Transactional(propagation = Propagation.MANDATORY)
    public void recordError(long syncTargetId, SyncPass pass, @Nullable String error) {
        change(syncTargetId, repository -> {
            switch (pass) {
                case RECENT -> repository.setRecentSyncError(error);
                case HISTORICAL_BACKFILL -> repository.setHistoricalBackfillSyncError(error);
            }
        });
    }

    @Override
    @Transactional(propagation = Propagation.MANDATORY)
    public void recordRecentWindow(long syncTargetId, SyncCursorKind kind, @Nullable RecentWindow window) {
        String cursor = window == null ? null : window.resumeCursor();
        Instant startedAt = window == null ? null : window.startedAt();
        change(syncTargetId, repository -> {
            switch (kind) {
                case ISSUE -> {
                    repository.setIssueRecentCursor(cursor);
                    repository.setIssueRecentWindowStart(startedAt);
                }
                case PULL_REQUEST -> {
                    repository.setPullRequestRecentCursor(cursor);
                    repository.setPullRequestRecentWindowStart(startedAt);
                }
            }
        });
    }

    @Override
    @Transactional(propagation = Propagation.MANDATORY)
    public void recordCursor(long syncTargetId, SyncCursorKind kind, @Nullable String cursor) {
        change(syncTargetId, repository -> {
            switch (kind) {
                case ISSUE -> repository.setIssueSyncCursor(cursor);
                case PULL_REQUEST -> repository.setPullRequestSyncCursor(cursor);
            }
        });
    }

    @Override
    @Transactional(propagation = Propagation.MANDATORY)
    public void recordBackfill(
            long syncTargetId,
            SyncCursorKind kind,
            @Nullable Integer highWaterMark,
            @Nullable Integer checkpoint,
            @Nullable Instant lastRunAt) {
        change(syncTargetId, repository -> {
            switch (kind) {
                case ISSUE -> {
                    if (highWaterMark != null) repository.setIssueBackfillHighWaterMark(highWaterMark);
                    if (checkpoint != null) repository.setIssueBackfillCheckpoint(checkpoint);
                }
                case PULL_REQUEST -> {
                    if (highWaterMark != null) repository.setPullRequestBackfillHighWaterMark(highWaterMark);
                    if (checkpoint != null) repository.setPullRequestBackfillCheckpoint(checkpoint);
                }
            }
            if (lastRunAt != null) repository.setBackfillLastRunAt(lastRunAt);
        });
    }

    @Override
    @Transactional(propagation = Propagation.MANDATORY)
    public boolean restartBackfill(
            long workspaceId, long syncTargetId, int providerCount, long storedCount, boolean incompleteCoverage) {
        return connected.restartCompletedBackfill(
                        workspaceId, syncTargetId, providerCount, storedCount, incompleteCoverage)
                == 1;
    }

    @Override
    public RepositoryReads capture(long workspaceId, long serverId, long connectionId, long syncTargetId) {
        return observations.capture(workspaceId, serverId, connectionId, syncTargetId);
    }

    @Override
    @Transactional(propagation = Propagation.MANDATORY)
    public void recordLoss(ReadersRead read) {
        observations.recordLoss(read);
    }

    @Override
    public boolean listingDue(long workspaceId, long syncTargetId, Instant renewBefore) {
        return connected.readersListingDue(workspaceId, syncTargetId, renewBefore);
    }

    @Override
    @Transactional(propagation = Propagation.MANDATORY)
    public boolean storeReaders(ReadersRead read, String outcome, List<Long> readerNativeIds) {
        return access.storeReaders(read.scopeId(), read, outcome, readerNativeIds.toArray(Long[]::new));
    }

    @Override
    public boolean isUnavailable(long workspaceId, long syncTargetId) {
        return connected.existsByWorkspaceIdAndIdAndUnavailableSinceIsNotNull(workspaceId, syncTargetId);
    }

    @Override
    @Transactional(propagation = Propagation.MANDATORY)
    public boolean reserveCheck(long workspaceId, long syncTargetId, Instant now, Instant reservedUntil) {
        return connected.reserveUnavailableRecheck(workspaceId, syncTargetId, now, reservedUntil) == 1;
    }

    @Override
    @Transactional(propagation = Propagation.MANDATORY)
    public void checkAgain(long workspaceId, long syncTargetId) {
        connected.retryUnavailable(workspaceId, syncTargetId);
    }

    @Override
    @Transactional(propagation = Propagation.MANDATORY)
    public void checkAllAgain(long workspaceId, long connectionId) {
        connected.recheckUnavailable(workspaceId, connectionId);
    }

    private void change(long syncTargetId, Consumer<ConnectedRepository> change) {
        connected.findById(syncTargetId).ifPresent(change);
    }

    private static SyncTarget target(ConnectedRepository row) {
        return new SyncTarget(
                row.getId(),
                row.getWorkspaceId(),
                row.getConnectionId(),
                row.getNativeId(),
                row.getNameWithOwner(),
                row.getLabelsSyncedAt(),
                row.getMilestonesSyncedAt(),
                row.getIssuesSyncedAt(),
                row.getPullRequestsSyncedAt(),
                row.getCollaboratorsSyncedAt(),
                row.getRepositorySyncedAt(),
                row.getUnavailableSince(),
                row.getRecentSyncError(),
                row.getIssueBackfillHighWaterMark(),
                row.getIssueBackfillCheckpoint(),
                row.getPullRequestBackfillHighWaterMark(),
                row.getPullRequestBackfillCheckpoint(),
                row.getBackfillLastRunAt(),
                row.getIssueSyncCursor(),
                row.getPullRequestSyncCursor(),
                RecentWindow.of(row.getIssueRecentCursor(), row.getIssueRecentWindowStart()),
                RecentWindow.of(row.getPullRequestRecentCursor(), row.getPullRequestRecentWindowStart()));
    }
}
