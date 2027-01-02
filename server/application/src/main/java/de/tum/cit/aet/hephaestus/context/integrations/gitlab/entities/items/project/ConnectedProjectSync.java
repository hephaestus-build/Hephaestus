package de.tum.cit.aet.hephaestus.context.integrations.gitlab.entities.items.project;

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

/** What the sync stores about the connected projects of GitLab. */
@Component
@RequiredArgsConstructor
class ConnectedProjectSync implements ToolSyncTargets {
    private final ConnectedProjectRepository connected;
    private final ConnectedProjectSyncQueries queries;
    private final ProjectObservationStore observations;

    @PersistenceContext
    private @Nullable EntityManager entityManager;

    @Override
    public Optional<SyncTarget> find(long syncTargetId) {
        return connected.findById(syncTargetId).map(ConnectedProjectSync::target);
    }

    @Override
    @Transactional(propagation = Propagation.MANDATORY)
    public Optional<SyncTarget> lock(long syncTargetId) {
        var entities = Objects.requireNonNull(entityManager);
        entities.flush();
        var project = entities.find(ConnectedProject.class, syncTargetId, LockModeType.PESSIMISTIC_WRITE);
        if (project == null) return Optional.empty();
        entities.refresh(project);
        return Optional.of(target(project));
    }

    @Override
    public List<SyncTarget> ofConnection(long workspaceId, long connectionId) {
        return connected.findAllByWorkspaceIdAndConnectionId(workspaceId, connectionId).stream()
                .map(ConnectedProjectSync::target)
                .toList();
    }

    @Override
    public List<SyncTarget> ofRepository(long serverId, long nativeId) {
        return connected
                .activeInWorkspace(OrganizationJobs.currentWorkspace().orElseThrow(), serverId, nativeId)
                .stream()
                .map(ConnectedProjectSync::target)
                .toList();
    }

    @Override
    @Transactional(propagation = Propagation.MANDATORY)
    public void recordRead(long syncTargetId, SyncType part, Instant readAt) {
        change(syncTargetId, project -> {
            switch (part) {
                case LABELS -> project.setLabelsSyncedAt(readAt);
                case MILESTONES -> project.setMilestonesSyncedAt(readAt);
                case ISSUES -> project.setIssuesSyncedAt(readAt);
                case PULL_REQUESTS -> project.setMergeRequestsSyncedAt(readAt);
                case COLLABORATORS -> project.setCollaboratorsSyncedAt(readAt);
                case FULL_REPOSITORY -> project.setRepositorySyncedAt(readAt);
            }
        });
    }

    @Override
    @Transactional(propagation = Propagation.MANDATORY)
    public void recordError(long syncTargetId, SyncPass pass, @Nullable String error) {
        change(syncTargetId, project -> {
            switch (pass) {
                case RECENT -> project.setRecentSyncError(error);
                case HISTORICAL_BACKFILL -> project.setHistoricalBackfillSyncError(error);
            }
        });
    }

    @Override
    @Transactional(propagation = Propagation.MANDATORY)
    public void recordRecentWindow(long syncTargetId, SyncCursorKind kind, @Nullable RecentWindow window) {
        String cursor = window == null ? null : window.resumeCursor();
        Instant startedAt = window == null ? null : window.startedAt();
        change(syncTargetId, project -> {
            switch (kind) {
                case ISSUE -> {
                    project.setIssueRecentCursor(cursor);
                    project.setIssueRecentWindowStart(startedAt);
                }
                case PULL_REQUEST -> {
                    project.setMergeRequestRecentCursor(cursor);
                    project.setMergeRequestRecentWindowStart(startedAt);
                }
            }
        });
    }

    @Override
    @Transactional(propagation = Propagation.MANDATORY)
    public void recordCursor(long syncTargetId, SyncCursorKind kind, @Nullable String cursor) {
        change(syncTargetId, project -> {
            switch (kind) {
                case ISSUE -> project.setIssueSyncCursor(cursor);
                case PULL_REQUEST -> project.setMergeRequestSyncCursor(cursor);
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
        change(syncTargetId, project -> {
            switch (kind) {
                case ISSUE -> {
                    if (highWaterMark != null) project.setIssueBackfillHighWaterMark(highWaterMark);
                    if (checkpoint != null) project.setIssueBackfillCheckpoint(checkpoint);
                }
                case PULL_REQUEST -> {
                    if (highWaterMark != null) project.setMergeRequestBackfillHighWaterMark(highWaterMark);
                    if (checkpoint != null) project.setMergeRequestBackfillCheckpoint(checkpoint);
                }
            }
            if (lastRunAt != null) project.setBackfillLastRunAt(lastRunAt);
        });
    }

    @Override
    @Transactional(propagation = Propagation.MANDATORY)
    public boolean restartBackfill(
            long workspaceId, long syncTargetId, int providerCount, long storedCount, boolean incompleteCoverage) {
        return queries.restartBackfill(workspaceId, syncTargetId, providerCount, storedCount, incompleteCoverage) == 1;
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
        return queries.listingDue(workspaceId, syncTargetId, renewBefore);
    }

    @Override
    @Transactional(propagation = Propagation.MANDATORY)
    public boolean storeReaders(ReadersRead read, String outcome, List<Long> readerNativeIds) {
        return queries.storeReaders(read.scopeId(), read, outcome, readerNativeIds.toArray(Long[]::new));
    }

    @Override
    public boolean isUnavailable(long workspaceId, long syncTargetId) {
        return queries.isUnavailable(workspaceId, syncTargetId);
    }

    @Override
    @Transactional(propagation = Propagation.MANDATORY)
    public boolean reserveCheck(long workspaceId, long syncTargetId, Instant now, Instant reservedUntil) {
        return queries.reserveCheck(workspaceId, syncTargetId, now, reservedUntil) == 1;
    }

    @Override
    @Transactional(propagation = Propagation.MANDATORY)
    public void checkAgain(long workspaceId, long syncTargetId) {
        queries.checkAgain(workspaceId, syncTargetId);
    }

    @Override
    @Transactional(propagation = Propagation.MANDATORY)
    public void checkAllAgain(long workspaceId, long connectionId) {
        queries.checkAllAgain(workspaceId, connectionId);
    }

    private void change(long syncTargetId, Consumer<ConnectedProject> change) {
        connected.findById(syncTargetId).ifPresent(change);
    }

    private static SyncTarget target(ConnectedProject row) {
        return new SyncTarget(
                row.getId(),
                row.getWorkspaceId(),
                row.getConnectionId(),
                row.getNativeId(),
                row.getPathWithNamespace(),
                row.getLabelsSyncedAt(),
                row.getMilestonesSyncedAt(),
                row.getIssuesSyncedAt(),
                row.getMergeRequestsSyncedAt(),
                row.getCollaboratorsSyncedAt(),
                row.getRepositorySyncedAt(),
                row.getUnavailableSince(),
                row.getRecentSyncError(),
                row.getIssueBackfillHighWaterMark(),
                row.getIssueBackfillCheckpoint(),
                row.getMergeRequestBackfillHighWaterMark(),
                row.getMergeRequestBackfillCheckpoint(),
                row.getBackfillLastRunAt(),
                row.getIssueSyncCursor(),
                row.getMergeRequestSyncCursor(),
                RecentWindow.of(row.getIssueRecentCursor(), row.getIssueRecentWindowStart()),
                RecentWindow.of(row.getMergeRequestRecentCursor(), row.getMergeRequestRecentWindowStart()));
    }
}
