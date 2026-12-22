package de.tum.cit.aet.hephaestus.work.scm.github.installation.adoption;

import static de.tum.cit.aet.hephaestus.platform.persistence.TransactionCallbacks.afterCommit;

import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.work.scm.github.lifecycle.GitHubInstallationProvisioning;
import de.tum.cit.aet.hephaestus.work.scm.github.workspace.GitHubWorkspaceDataSyncTrigger;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.core.task.AsyncTaskExecutor;
import org.springframework.stereotype.Component;

/**
 * A person connects a workspace to an installation. GitHub reports a new installation as a webhook too, in any order, and
 * the later of the two links the organization and starts the sync. After a webhook, or for an installation that the
 * workspace used before, no event is still to come, so this class does it.
 */
@Component
@ConditionalOnServerRole
public class GitHubInstallationReconnection {

    private static final Logger log = LoggerFactory.getLogger(GitHubInstallationReconnection.class);

    private final GitHubInstallationRequests requests;
    private final GitHubInstallationReader github;
    private final GitHubInstallationProvisioning provisioning;
    private final GitHubWorkspaceDataSyncTrigger dataSync;
    private final AsyncTaskExecutor monitoringExecutor;

    GitHubInstallationReconnection(
            GitHubInstallationRequests requests,
            GitHubInstallationReader github,
            GitHubInstallationProvisioning provisioning,
            GitHubWorkspaceDataSyncTrigger dataSync,
            @Qualifier("monitoringExecutor") AsyncTaskExecutor monitoringExecutor) {
        this.requests = requests;
        this.github = github;
        this.provisioning = provisioning;
        this.dataSync = dataSync;
        this.monitoringExecutor = monitoringExecutor;
    }

    /** Holds the installation in the transaction that connects it, before any workspace or connection row. */
    public void hold(long installationId) {
        requests.hold(installationId);
    }

    /** Records the workspace in the same transaction, after the connection is active. */
    public void connected(long installationId, long workspaceId) {
        if (requests.bindRecorded(installationId, workspaceId))
            afterCommit(() -> monitoringExecutor.execute(() -> finish(installationId, workspaceId)));
    }

    /** The next server start does the same, so a failure here only delays it. */
    private void finish(long installationId, long workspaceId) {
        try {
            var live = github.read(installationId);
            var account = live.account();
            var workspace = provisioning.createOrUpdateFromInstallation(
                    installationId,
                    account.id(),
                    account.login(),
                    live.kind(),
                    account.avatarUrl(),
                    live.repositorySelection());
            if (workspace != null) dataSync.syncOnStartup(workspaceId, true);
        } catch (RuntimeException e) {
            log.warn(
                    "Failed to finish a GitHub connection: installationId={}, workspaceId={}, error={}",
                    installationId,
                    workspaceId,
                    e.getClass().getSimpleName());
        }
    }
}
