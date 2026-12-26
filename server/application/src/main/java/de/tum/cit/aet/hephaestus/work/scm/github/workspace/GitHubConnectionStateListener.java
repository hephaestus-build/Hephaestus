package de.tum.cit.aet.hephaestus.work.scm.github.workspace;

import de.tum.cit.aet.hephaestus.accounts.identity.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.connections.connection.ActiveConnections;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionLifecycleEvent;
import de.tum.cit.aet.hephaestus.platform.persistence.TransactionCallbacks;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.workspaces.spi.WorkspaceRoots;
import de.tum.cit.aet.hephaestus.workspaces.spi.WorkspaceSummaryQuery;
import de.tum.cit.aet.hephaestus.workspaces.spi.WorkspaceSummaryQuery.WorkspaceState;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.context.event.EventListener;
import org.springframework.core.task.AsyncTaskExecutor;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.event.TransactionPhase;
import org.springframework.transaction.event.TransactionalEventListener;

/**
 * How the workspace of a GitHub connection follows its state. The activation of a stored token or an App installation
 * starts one {@code INITIAL} job after the commit. The workspace pauses while GitHub suspends the installation, and the
 * end of that pause starts one {@code INITIAL} job too. For an App installation, the job first adds the monitors of its
 * repositories.
 *
 * <p>A sync that does not start or fails costs freshness only: the scheduled reconciliation repairs it.
 */
@Component
@ConditionalOnServerRole
public class GitHubConnectionStateListener {

    private static final Logger log = LoggerFactory.getLogger(GitHubConnectionStateListener.class);

    private final ActiveConnections sources;
    private final WorkspaceSummaryQuery workspaces;
    private final WorkspaceRoots workspaceRoots;
    private final GitHubDataSyncTrigger dataSyncTrigger;
    private final AsyncTaskExecutor monitoringExecutor;

    public GitHubConnectionStateListener(
            ActiveConnections sources,
            WorkspaceSummaryQuery workspaces,
            WorkspaceRoots workspaceRoots,
            GitHubDataSyncTrigger dataSyncTrigger,
            @Qualifier("monitoringExecutor") AsyncTaskExecutor monitoringExecutor) {
        this.sources = sources;
        this.workspaces = workspaces;
        this.workspaceRoots = workspaceRoots;
        this.dataSyncTrigger = dataSyncTrigger;
        this.monitoringExecutor = monitoringExecutor;
    }

    @Transactional(propagation = Propagation.NOT_SUPPORTED)
    @TransactionalEventListener(phase = TransactionPhase.AFTER_COMMIT)
    public void onActivated(ConnectionLifecycleEvent.Activated event) {
        if (event.kind() == IntegrationKind.GITHUB) startSync(event.workspaceId(), event.connectionId());
    }

    /** An admin's own pause stays when GitHub's ends, and a workspace that stays paused gets no sync. */
    @EventListener
    @Transactional(propagation = Propagation.MANDATORY)
    public void onSuspensionReported(ConnectionLifecycleEvent.SuspensionReported event) {
        if (event.kind() != IntegrationKind.GITHUB) return;
        if (event.suspended()) {
            if (workspaceRoots.suspend(event.workspaceId())) {
                log.info(
                        "Suspended workspace while GitHub suspends its installation: workspaceId={}, connectionId={}",
                        event.workspaceId(),
                        event.connectionId());
            }
        } else if (workspaceRoots.resume(event.workspaceId())) {
            log.info(
                    "Resumed workspace after GitHub ended the suspension: workspaceId={}, connectionId={}",
                    event.workspaceId(),
                    event.connectionId());
            TransactionCallbacks.afterCommit(() -> startSync(event.workspaceId(), event.connectionId()));
        }
    }

    private void startSync(long workspaceId, long connectionId) {
        monitoringExecutor.execute(() -> {
            try {
                if (syncs(workspaceId, connectionId)) dataSyncTrigger.syncNewConnection(workspaceId);
            } catch (Exception e) {
                log.error("Failed sync of a GitHub connection: workspaceId={}", workspaceId, e);
            }
        });
    }

    /** The workspace can pause and the connection can end between the event and this run. */
    private boolean syncs(long workspaceId, long connectionId) {
        return workspaces.findState(workspaceId).filter(WorkspaceState::active).isPresent()
                && sources.findActive(workspaceId, IntegrationKind.GITHUB)
                        .filter(source -> source.connectionId() == connectionId)
                        .isPresent();
    }
}
