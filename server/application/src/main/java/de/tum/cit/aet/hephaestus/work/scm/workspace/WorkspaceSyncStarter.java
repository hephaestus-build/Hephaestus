package de.tum.cit.aet.hephaestus.work.scm.workspace;

import de.tum.cit.aet.hephaestus.connections.connection.ActiveConnection;
import de.tum.cit.aet.hephaestus.connections.connection.ActiveConnection.InstallationFacts;
import de.tum.cit.aet.hephaestus.connections.connection.ActiveConnections;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionProblemType;
import de.tum.cit.aet.hephaestus.connections.connection.CredentialUnreadableException;
import de.tum.cit.aet.hephaestus.connections.provider.AuthMode;
import de.tum.cit.aet.hephaestus.platform.errors.MaintenanceInProgressException;
import de.tum.cit.aet.hephaestus.work.sync.SyncJobConflictException;
import de.tum.cit.aet.hephaestus.work.sync.SyncJobRequest;
import de.tum.cit.aet.hephaestus.work.sync.SyncJobTrigger;
import de.tum.cit.aet.hephaestus.work.sync.SyncRuns;
import de.tum.cit.aet.hephaestus.workspaces.context.WorkspaceContext;
import de.tum.cit.aet.hephaestus.workspaces.context.WorkspaceContextHolder;
import de.tum.cit.aet.hephaestus.workspaces.spi.WorkspaceSyncStart;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.core.task.TaskRejectedException;
import org.springframework.dao.DataAccessException;
import org.springframework.stereotype.Component;
import org.springframework.transaction.TransactionException;

/** Requests a read of the changes that a workspace missed during a pause. */
@Component
class WorkspaceSyncStarter implements WorkspaceSyncStart {
    private static final Logger log = LoggerFactory.getLogger(WorkspaceSyncStarter.class);

    private final ActiveConnections sources;
    private final ObjectProvider<SyncRuns> runs;

    WorkspaceSyncStarter(ActiveConnections sources, ObjectProvider<SyncRuns> runs) {
        this.runs = runs;
        this.sources = sources;
    }

    @Override
    public void start(WorkspaceContext workspace) {
        try {
            var source = sources.findActive(workspace.id()).orElse(null);
            if (source == null) {
                log.info("Skipped sync: reason=noActiveSource, workspaceId={}", workspace.id());
                return;
            }
            // The log lines of the sync name the installation.
            WorkspaceContextHolder.setContext(new WorkspaceContext(
                    workspace.id(),
                    workspace.slug(),
                    workspace.displayName(),
                    workspace.accountType(),
                    InstallationFacts.installationOf(source).orElse(null),
                    workspace.roles()));
            if (!hasNeededToken(workspace.id(), source)) return;
            resume(workspace.id(), source);
        } catch (SyncJobConflictException
                | TaskRejectedException
                | DataAccessException
                | TransactionException
                | MaintenanceInProgressException later) {
            // Leave the resume open while another job or a temporary failure prevents the roster read.
            throw later;
        } catch (Exception e) {
            log.error(
                    "Failed to request sync on resume: workspaceId={}, errorType={}",
                    workspace.id(),
                    e.getClass().getName(),
                    e);
        } finally {
            WorkspaceContextHolder.clearContext();
        }
    }

    private void resume(long workspaceId, ActiveConnection source) {
        var stored = runs.getIfAvailable();
        if (stored == null
                || !stored.continues(source.kind())
                || source.has(ConnectionProblemType.PROVIDER_SUSPENDED)) {
            return;
        }
        try {
            stored.request(
                    new SyncJobRequest(
                            workspaceId,
                            source.connectionId(),
                            source.kind(),
                            stored.resumeType(source.kind()),
                            SyncJobTrigger.LIFECYCLE,
                            null),
                    null);
        } catch (SyncJobConflictException waiting) {
            var active = waiting.activeJob();
            if (active.getType() != stored.resumeType(source.kind()) || active.getTrigger() == SyncJobTrigger.SYSTEM) {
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
            if (sources.hasToken(workspaceId, source.kind())) return true;
            log.info(
                    "Skipped workspace activation: reason=patModeWithoutToken, workspaceId={}, kind={}",
                    workspaceId,
                    source.kind());
        } catch (CredentialUnreadableException e) {
            log.error(
                    "Skipped workspace activation: reason=credentialUnreadable, workspaceId={}, connectionId={}, kind={}",
                    workspaceId,
                    e.connectionId(),
                    e.kind());
        }
        return false;
    }
}
