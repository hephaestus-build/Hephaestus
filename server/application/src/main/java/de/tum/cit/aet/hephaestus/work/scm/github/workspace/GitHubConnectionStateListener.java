package de.tum.cit.aet.hephaestus.work.scm.github.workspace;

import de.tum.cit.aet.hephaestus.accounts.identity.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.connections.api.ConnectionLifecycleEvent;
import de.tum.cit.aet.hephaestus.connections.api.SourceConnections;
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
 * Starts the first sync of a GitHub connection, of a stored token and of an App installation. Every way in activates the
 * connection in one transaction with the workspace and its monitors, so one activation starts one {@code INITIAL} job.
 *
 * <p>A sync that does not start or fails costs freshness only: the scheduled reconciliation repairs it.
 */
@Component
@ConditionalOnServerRole
public class GitHubConnectionStateListener {

    private static final Logger log = LoggerFactory.getLogger(GitHubConnectionStateListener.class);

    private final SourceConnections sources;
    private final WorkspaceSummaryQuery workspaces;
    private final GitHubWorkspaceDataSyncTrigger dataSyncTrigger;
    private final AsyncTaskExecutor monitoringExecutor;

    public GitHubConnectionStateListener(
            SourceConnections sources,
            WorkspaceSummaryQuery workspaces,
            GitHubWorkspaceDataSyncTrigger dataSyncTrigger,
            @Qualifier("monitoringExecutor") AsyncTaskExecutor monitoringExecutor) {
        this.sources = sources;
        this.workspaces = workspaces;
        this.dataSyncTrigger = dataSyncTrigger;
        this.monitoringExecutor = monitoringExecutor;
    }

    @Transactional(propagation = Propagation.NOT_SUPPORTED)
    @TransactionalEventListener(phase = TransactionPhase.AFTER_COMMIT)
    public void onActivated(ConnectionLifecycleEvent.Activated event) {
        if (event.kind() != IntegrationKind.GITHUB) {
            return;
        }
        monitoringExecutor.execute(() -> {
            try {
                if (syncs(event)) dataSyncTrigger.syncNewConnection(event.workspaceId());
            } catch (Exception e) {
                log.error("Failed first sync of a GitHub connection: workspaceId={}", event.workspaceId(), e);
            }
        });
    }

    /** The workspace can pause and the connection can end between the activation and this run. */
    private boolean syncs(ConnectionLifecycleEvent.Activated event) {
        return workspaces
                        .findState(event.workspaceId())
                        .filter(WorkspaceState::active)
                        .isPresent()
                && sources.findActive(event.workspaceId(), IntegrationKind.GITHUB)
                        .filter(source -> source.connectionId() == event.connectionId())
                        .isPresent();
    }
}
