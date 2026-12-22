package de.tum.cit.aet.hephaestus.work.scm.github.workspace;

import static de.tum.cit.aet.hephaestus.platform.persistence.TransactionCallbacks.afterCommit;

import de.tum.cit.aet.hephaestus.connections.provider.ProvisioningListener;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.work.scm.github.lifecycle.GitHubInstallationLifecycle;
import de.tum.cit.aet.hephaestus.work.scm.github.lifecycle.GitHubInstallationProvisioning;
import de.tum.cit.aet.hephaestus.work.scm.workspace.WorkspaceRepositoryMonitorService;
import de.tum.cit.aet.hephaestus.workspaces.RepositorySelection;
import de.tum.cit.aet.hephaestus.workspaces.WorkspaceScopeFilter;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import org.jspecify.annotations.Nullable;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.core.task.AsyncTaskExecutor;
import org.springframework.stereotype.Component;

/** Changes the workspace and the repositories of an installation, for Connections and for the GitHub events of Work. */
@Component
@ConditionalOnServerRole
public class GitHubWorkspaceProvisioningAdapter implements ProvisioningListener {

    private static final Logger log = LoggerFactory.getLogger(GitHubWorkspaceProvisioningAdapter.class);

    private final GitHubInstallationLifecycle installationLifecycle;
    private final GitHubInstallationProvisioning installationProvisioning;
    private final WorkspaceRepositoryMonitorService repositoryMonitorService;
    private final WorkspaceScopeFilter workspaceScopeFilter;

    private final GitHubWorkspaceDataSyncTrigger dataSyncTrigger;
    private final AsyncTaskExecutor monitoringExecutor;

    public GitHubWorkspaceProvisioningAdapter(
            GitHubInstallationLifecycle installationLifecycle,
            GitHubInstallationProvisioning installationProvisioning,
            WorkspaceRepositoryMonitorService repositoryMonitorService,
            WorkspaceScopeFilter workspaceScopeFilter,
            GitHubWorkspaceDataSyncTrigger dataSyncTrigger,
            @Qualifier("monitoringExecutor") AsyncTaskExecutor monitoringExecutor) {
        this.installationLifecycle = installationLifecycle;
        this.installationProvisioning = installationProvisioning;
        this.repositoryMonitorService = repositoryMonitorService;
        this.workspaceScopeFilter = workspaceScopeFilter;
        this.dataSyncTrigger = dataSyncTrigger;
        this.monitoringExecutor = monitoringExecutor;
    }

    @Override
    public Optional<OrganizationWorkspace> lockForOrganization(long accountId) {
        return installationProvisioning.lockForOrganization(accountId);
    }

    @Override
    public Optional<Long> provision(
            InstallationData installation,
            @Nullable RepositorySelection selection,
            @Nullable Long workspaceId,
            @Nullable Long ownerAccountId) {
        return installationProvisioning.provision(installation, selection, workspaceId, ownerAccountId);
    }

    @Override
    public void onInstallationReported(InstallationData installation, String repositorySelection) {
        RepositorySelection selection = parseRepositorySelection(repositorySelection);
        installationLifecycle.updateRepositorySelection(installation.installationId(), selection);
        installationProvisioning.recordOrganization(installation);
        log.debug(
                "Updated repository selection: installationId={}, selection={}",
                installation.installationId(),
                selection);
    }

    @Override
    public void onInstallationDeleted(long installationId) {
        installationLifecycle.closeWorkspaceForInstallation(installationId);
    }

    @Override
    public void onRepositoriesAdded(long installationId, List<RepositorySnapshot> repositories) {
        List<RepositorySnapshot> allowedRepos = repositories.stream()
                .filter(r -> workspaceScopeFilter.isGitHubRepositoryAllowed(r.nameWithOwner()))
                .toList();

        if (allowedRepos.size() < repositories.size()) {
            log.debug(
                    "Filtered repositories by scope: installationId={}, allowed={}, total={}",
                    installationId,
                    allowedRepos.size(),
                    repositories.size());
        }

        if (allowedRepos.isEmpty()) {
            log.debug("No repositories to add after filtering: installationId={}", installationId);
            return;
        }

        for (RepositorySnapshot snapshot : allowedRepos) {
            repositoryMonitorService.ensureRepositoryAndMonitorFromSnapshot(installationId, snapshot);
        }
        log.info("Added repositories to monitor: installationId={}, repoCount={}", installationId, allowedRepos.size());
    }

    /** A removal keeps the native repository id carried by the payload; null only for a payload that omitted it. */
    public record RepositoryRemoval(@Nullable Long nativeId, String nameWithOwner) {}

    public void onRepositoriesRemoved(long installationId, List<RepositoryRemoval> repositories) {
        for (RepositoryRemoval repository : repositories) {
            repositoryMonitorService.removeRepositoryMonitorForInstallation(
                    installationId, repository.nameWithOwner(), repository.nativeId());
        }
        log.info("Handled repository removals: installationId={}, repoCount={}", installationId, repositories.size());
    }

    public void onAccountRenamed(long installationId, @Nullable String oldLogin, String newLogin, Instant observedAt) {
        installationLifecycle.handleAccountRename(installationId, oldLogin, newLogin, observedAt);
    }

    @Override
    public void onInstallationSuspended(long installationId) {
        installationLifecycle.suspendForInstallation(installationId);
        log.info("Suspended installation: installationId={}", installationId);
    }

    @Override
    public void onInstallationResumed(long installationId) {
        installationLifecycle.resumeForInstallation(installationId);
    }

    @Override
    public void onInstallationSyncRequested(long workspaceId) {
        afterCommit(() -> syncResumed(workspaceId));
    }

    private void syncResumed(long workspaceId) {
        log.info("Starting sync for resumed installation: workspaceId={}", workspaceId);

        monitoringExecutor.execute(() -> {
            try {
                dataSyncTrigger.syncAllRepositories(workspaceId);
                log.info("Completed sync for resumed installation: workspaceId={}", workspaceId);
            } catch (Exception e) {
                log.error("Failed sync for resumed installation: workspaceId={}", workspaceId, e);
            }
        });
    }

    private RepositorySelection parseRepositorySelection(String selection) {
        if ("all".equalsIgnoreCase(selection)) {
            return RepositorySelection.ALL;
        }
        return RepositorySelection.SELECTED;
    }
}
