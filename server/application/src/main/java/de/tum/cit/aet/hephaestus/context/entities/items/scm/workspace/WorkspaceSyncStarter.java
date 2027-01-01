package de.tum.cit.aet.hephaestus.context.entities.items.scm.workspace;

import de.tum.cit.aet.hephaestus.context.connections.connection.ActiveConnection;
import de.tum.cit.aet.hephaestus.context.connections.connection.ActiveConnections;
import de.tum.cit.aet.hephaestus.context.connections.connection.ActiveConnections.ConnectionStatus;
import de.tum.cit.aet.hephaestus.context.connections.connection.ConnectionProblemType;
import de.tum.cit.aet.hephaestus.context.connections.connection.CredentialUnreadableException;
import de.tum.cit.aet.hephaestus.context.connections.integrations.AuthMode;
import de.tum.cit.aet.hephaestus.context.sync.SyncJobConflictException;
import de.tum.cit.aet.hephaestus.context.sync.SyncJobRequest;
import de.tum.cit.aet.hephaestus.context.sync.SyncJobTrigger;
import de.tum.cit.aet.hephaestus.context.sync.SyncRuns;
import de.tum.cit.aet.hephaestus.context.sync.SyncStateConflictException;
import de.tum.cit.aet.hephaestus.organizations.workspaces.contract.WorkspaceResumedEvent;
import de.tum.cit.aet.hephaestus.organizations.workspaces.spi.WorkspaceEventScope;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.platform.web.errors.EntityNotFoundException;
import de.tum.cit.aet.hephaestus.platform.web.errors.MaintenanceInProgressException;
import lombok.RequiredArgsConstructor;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.core.task.TaskRejectedException;
import org.springframework.dao.DataAccessException;
import org.springframework.modulith.events.ApplicationModuleListener;
import org.springframework.scheduling.annotation.Async;
import org.springframework.stereotype.Component;
import org.springframework.transaction.TransactionException;
import org.springframework.transaction.annotation.Propagation;

/** Requests a read of the changes that a workspace missed during a pause. */
@Component
@ConditionalOnServerRole
@RequiredArgsConstructor
public class WorkspaceSyncStarter {
    private static final Logger log = LoggerFactory.getLogger(WorkspaceSyncStarter.class);

    private final WorkspaceEventScope scope;
    private final ActiveConnections sources;
    private final ConnectionStatus connectionStatus;
    private final SyncRuns runs;

    @Async("monitoringExecutor")
    @ApplicationModuleListener(propagation = Propagation.NOT_SUPPORTED)
    public void onResumed(WorkspaceResumedEvent event) {
        long workspaceId = event.workspaceId();
        try {
            if (scope.admitted(workspaceId).isEmpty()) return;
            for (var source : sources.activeSources(workspaceId)) {
                try {
                    if (hasNeededToken(workspaceId, source)) resume(workspaceId, source);
                } catch (EntityNotFoundException | SyncStateConflictException ended) {
                    // A connection that ended does not stop another source from resuming.
                }
            }
        } catch (SyncJobConflictException
                | TaskRejectedException
                | DataAccessException
                | TransactionException
                | MaintenanceInProgressException later) {
            throw later;
        } catch (EntityNotFoundException | SyncStateConflictException ended) {
            // The connection ended or the workspace paused again. A later resume makes its own request.
        } catch (RuntimeException failure) {
            log.error(
                    "Failed to request sync on resume: workspaceId={}, errorType={}",
                    workspaceId,
                    failure.getClass().getName());
        }
    }

    private void resume(long workspaceId, ActiveConnection source) {
        if (!runs.continues(source.kind()) || source.has(ConnectionProblemType.PROVIDER_SUSPENDED)) {
            return;
        }
        try {
            runs.request(
                    new SyncJobRequest(
                            workspaceId,
                            source.connectionId(),
                            source.kind(),
                            runs.resumeType(source.kind()),
                            SyncJobTrigger.LIFECYCLE,
                            null),
                    null);
        } catch (SyncJobConflictException waiting) {
            var active = waiting.activeJob();
            if (active.getType() != runs.resumeType(source.kind()) || active.getTrigger() == SyncJobTrigger.SYSTEM) {
                throw waiting;
            }
            // A job of the requested type continues in its own row.
            log.debug("Sync already requested on resume: workspaceId={}", workspaceId);
        }
    }

    /** An app installation gets its tokens on demand and stores none. */
    private boolean hasNeededToken(long workspaceId, ActiveConnection source) {
        if (source.authMode() != AuthMode.ACCESS_TOKEN) return true;
        try {
            if (connectionStatus.hasToken(workspaceId, source.connectionId())) return true;
            log.info(
                    "Skipped workspace activation: reason=patModeWithoutToken, workspaceId={}, kind={}",
                    workspaceId,
                    source.kind());
        } catch (CredentialUnreadableException e) {
            log.error(
                    "Skipped workspace activation: reason=credentialUnreadable, workspaceId={}, connectionId={},"
                            + " kind={}",
                    workspaceId,
                    e.connectionId(),
                    e.kind());
        }
        return false;
    }
}
