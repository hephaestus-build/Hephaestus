package de.tum.cit.aet.hephaestus.work.scm.github.workspace;

import de.tum.cit.aet.hephaestus.accounts.identity.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.connections.connection.ActiveConnections;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionLifecycleEvent;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.workspaces.spi.WorkspaceSummaryQuery;
import de.tum.cit.aet.hephaestus.workspaces.spi.WorkspaceSummaryQuery.WorkspaceState;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.core.task.AsyncTaskExecutor;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.event.TransactionPhase;
import org.springframework.transaction.event.TransactionalEventListener;

/**
 * Starts one {@code INITIAL} job after the commit when a stored token or an App installation becomes active, and when
 * GitHub ends the suspension of an installation. For an App installation, the job first adds the monitors of its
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
    private final GitHubDataSyncTrigger dataSyncTrigger;
    private final AsyncTaskExecutor monitoringExecutor;

    public GitHubConnectionStateListener(
            ActiveConnections sources,
            WorkspaceSummaryQuery workspaces,
            GitHubDataSyncTrigger dataSyncTrigger,
            @Qualifier("monitoringExecutor") AsyncTaskExecutor monitoringExecutor) {
        this.sources = sources;
        this.workspaces = workspaces;
        this.dataSyncTrigger = dataSyncTrigger;
        this.monitoringExecutor = monitoringExecutor;
    }

    @Transactional(propagation = Propagation.NOT_SUPPORTED)
    @TransactionalEventListener(phase = TransactionPhase.AFTER_COMMIT)
    public void onActivated(ConnectionLifecycleEvent.Activated event) {
        if (event.kind() == IntegrationKind.GITHUB) startSync(event.workspaceId(), event.connectionId());
    }

    /** A workspace that an admin suspended gets its sync when the admin resumes it. */
    @Transactional(propagation = Propagation.NOT_SUPPORTED)
    @TransactionalEventListener(phase = TransactionPhase.AFTER_COMMIT)
    public void onSuspensionChanged(ConnectionLifecycleEvent.SuspensionChanged event) {
        if (event.kind() == IntegrationKind.GITHUB && !event.suspended())
            startSync(event.workspaceId(), event.connectionId());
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
