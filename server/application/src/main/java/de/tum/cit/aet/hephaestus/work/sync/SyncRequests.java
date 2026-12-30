package de.tum.cit.aet.hephaestus.work.sync;

import de.tum.cit.aet.hephaestus.accounts.identity.spi.IntegrationFamily;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionAccessRestoredEvent;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionState;
import de.tum.cit.aet.hephaestus.connections.connection.SyncConnections;
import de.tum.cit.aet.hephaestus.platform.errors.EntityNotFoundException;
import de.tum.cit.aet.hephaestus.platform.errors.MaintenanceInProgressException;
import de.tum.cit.aet.hephaestus.work.spi.RepositoryAvailabilityProvider;
import de.tum.cit.aet.hephaestus.workspaces.spi.WorkspaceSummaryQuery;
import java.util.Optional;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionTemplate;

/** Decides whether a connection can sync now, and stores the request as a PENDING job. */
@Service
@RequiredArgsConstructor
public class SyncRequests {
    private final SyncJobRepository jobs;
    private final SyncConnections connections;
    private final WorkspaceSummaryQuery workspaces;
    private final TransactionTemplate transactions;
    private final RepositoryAvailabilityProvider repositories;

    /** Manual syncs and restored access retry missing repositories without waiting for their daily retry. */
    void recheckUnavailableRepositories(SyncJob job) {
        if (job.getKind().family() == IntegrationFamily.SCM
                && job.getType() == SyncJobType.RECONCILIATION
                && (job.getTrigger() == SyncJobTrigger.MANUAL || job.getTrigger() == SyncJobTrigger.LIFECYCLE)) {
            repositories.recheckUnavailableRepositories(job.getWorkspaceId());
        }
    }

    /**
     * Stores the PENDING job and runs nothing.
     *
     * @param event the fact that asks for the sync, or null
     * @return empty if a later read already covers the event, or the event is of an earlier life of the connection
     */
    public Optional<SyncJob> request(SyncJobRequest request, @Nullable ConnectionAccessRestoredEvent event) {
        return admit(request, event).map(Admission::job);
    }

    record Admission(SyncJob job, long generation) {}

    Optional<Admission> admit(SyncJobRequest request, @Nullable ConnectionAccessRestoredEvent event) {
        long workspaceId = request.workspaceId();
        long connectionId = request.connectionId();
        try {
            return Optional.ofNullable(transactions.execute(status -> {
                // The PENDING row reserves the connection's one active slot, so none is reserved during a migration.
                if (!jobs.maintenanceBarrierLifted()) throw new MaintenanceInProgressException();
                var connection = holdActiveSource(workspaceId, connectionId);
                if (event != null
                        && (event.generation() != connection.generation()
                                || !event.kind().equals(connection.kind())
                                || event.readAfter() == null
                                || jobs.hasReadSince(
                                        workspaceId,
                                        connectionId,
                                        request.type(),
                                        event.readAfter(),
                                        SyncJobStatus.SUCCESSFUL))) return null;
                refuseWhileProviderSuspends(workspaceId, connectionId);
                Optional<SyncJob> active = jobs.findFirstByWorkspaceIdAndConnectionIdAndStatusInOrderByCreatedAtDesc(
                        workspaceId, connectionId, SyncJobStatus.ACTIVE);
                if (active.isPresent()) {
                    throw new SyncJobConflictException(active.get());
                }
                var job = jobs.saveAndFlush(new SyncJob(
                        workspaceId,
                        connectionId,
                        connection.kind(),
                        request.type(),
                        request.trigger(),
                        request.triggeredByAccountId()));
                return new Admission(job, connection.generation());
            }));
        } catch (DataIntegrityViolationException e) {
            // Re-read the partial-index race winner in a fresh transaction; the insert transaction aborted.
            Optional<SyncJob> raced = Optional.ofNullable(transactions.execute(
                            status -> jobs.findFirstByWorkspaceIdAndConnectionIdAndStatusInOrderByCreatedAtDesc(
                                    workspaceId, connectionId, SyncJobStatus.ACTIVE)))
                    .orElseGet(Optional::empty);
            if (raced.isPresent()) {
                throw new SyncJobConflictException(raced.get(), e);
            }
            throw e;
        }
    }

    /**
     * Holds the workspace and then the connection, for a transaction that stores or claims a job.
     *
     * @throws SyncStateConflictException if one of them is not active
     */
    SyncConnections.Source holdActiveSource(long workspaceId, long connectionId) {
        var workspace = workspaces
                .findStateForUpdate(workspaceId)
                .orElseThrow(() -> new EntityNotFoundException("Workspace", String.valueOf(workspaceId)));
        if (!workspace.active()) {
            throw new SyncStateConflictException(
                    "Cannot start sync for workspace " + workspaceId + " in status " + workspace.status());
        }
        var connection = connections
                .holdForSync(workspaceId, connectionId)
                .orElseThrow(() -> new EntityNotFoundException("Connection", connectionId));
        if (connection.state() != ConnectionState.ACTIVE) {
            throw new SyncStateConflictException(
                    "Cannot start sync for connection " + connectionId + " in state " + connection.state());
        }
        return connection;
    }

    void refuseWhileProviderSuspends(long workspaceId, long connectionId) {
        if (connections.providerSuspended(workspaceId, connectionId)) {
            throw new SyncStateConflictException(
                    "Cannot start sync for connection " + connectionId + " while its provider suspends it");
        }
    }

    boolean isWorkspaceActive(long workspaceId) {
        return workspaces
                .findState(workspaceId)
                .filter(WorkspaceSummaryQuery.WorkspaceState::active)
                .isPresent();
    }

    boolean canStart(long workspaceId, long connectionId) {
        return isWorkspaceActive(workspaceId) && !connections.providerSuspended(workspaceId, connectionId);
    }
}
