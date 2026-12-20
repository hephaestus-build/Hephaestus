package de.tum.cit.aet.hephaestus.integration.scm.github.workspace;

import static de.tum.cit.aet.hephaestus.core.TransactionCallbacks.afterCommit;

import de.tum.cit.aet.hephaestus.connections.integration.core.spi.ProvisioningListener;
import de.tum.cit.aet.hephaestus.core.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.integration.scm.github.installation.adoption.GitHubInstallationAccountKind;
import de.tum.cit.aet.hephaestus.integration.scm.github.installation.adoption.GitHubInstallationRequests;
import de.tum.cit.aet.hephaestus.integration.scm.github.lifecycle.GitHubInstallationLifecycle;
import de.tum.cit.aet.hephaestus.integration.scm.github.lifecycle.GitHubInstallationProvisioning;
import de.tum.cit.aet.hephaestus.integration.scm.workspace.WorkspaceRepositoryMonitorService;
import de.tum.cit.aet.hephaestus.workspaces.RepositorySelection;
import de.tum.cit.aet.hephaestus.workspaces.Workspace;
import de.tum.cit.aet.hephaestus.workspaces.WorkspaceScopeFilter;
import de.tum.cit.aet.hephaestus.workspaces.spi.WorkspaceSummaryQuery;
import java.time.Instant;
import java.util.List;
import org.jspecify.annotations.Nullable;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.core.task.AsyncTaskExecutor;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

@Component
@ConditionalOnServerRole
public class GitHubWorkspaceProvisioningAdapter implements ProvisioningListener {

    private static final Logger log = LoggerFactory.getLogger(GitHubWorkspaceProvisioningAdapter.class);

    private final GitHubInstallationLifecycle installationLifecycle;
    private final GitHubInstallationProvisioning installationProvisioning;
    private final WorkspaceRepositoryMonitorService repositoryMonitorService;
    private final WorkspaceScopeFilter workspaceScopeFilter;
    private final GitHubInstallationRequests installationRequests;
    private final WorkspaceSummaryQuery workspaces;

    private final GitHubWorkspaceDataSyncTrigger dataSyncTrigger;
    private final AsyncTaskExecutor monitoringExecutor;

    public GitHubWorkspaceProvisioningAdapter(
            GitHubInstallationLifecycle installationLifecycle,
            GitHubInstallationProvisioning installationProvisioning,
            WorkspaceRepositoryMonitorService repositoryMonitorService,
            WorkspaceScopeFilter workspaceScopeFilter,
            GitHubWorkspaceDataSyncTrigger dataSyncTrigger,
            @Qualifier("monitoringExecutor") AsyncTaskExecutor monitoringExecutor,
            GitHubInstallationRequests installationRequests,
            WorkspaceSummaryQuery workspaces) {
        this.workspaces = workspaces;
        this.installationLifecycle = installationLifecycle;
        this.installationProvisioning = installationProvisioning;
        this.installationRequests = installationRequests;
        this.repositoryMonitorService = repositoryMonitorService;
        this.workspaceScopeFilter = workspaceScopeFilter;
        this.dataSyncTrigger = dataSyncTrigger;
        this.monitoringExecutor = monitoringExecutor;
    }

    @Override
    public void onInstallationCreated(InstallationData installation) {
        if (installation == null) {
            log.warn("Skipped workspace provisioning: reason=nullInstallationData");
            return;
        }

        String accountLogin = installation.accountLogin();
        if (accountLogin == null) {
            log.debug(
                    "Skipped workspace provisioning: reason=missingAccountLogin, installationId={}",
                    installation.installationId());
            return;
        }
        if (!workspaceScopeFilter.isOrganizationAllowed(accountLogin)) {
            log.debug(
                    "Skipped workspace provisioning: reason=organizationFiltered, installationId={}",
                    installation.installationId());
            installationRequests.recordFiltered(
                    installation.installationId(),
                    installation.accountId(),
                    accountLogin,
                    mapAccountKind(installation.accountType()));
            return;
        }

        RepositorySelection selection = RepositorySelection.SELECTED;
        Workspace workspace = installationProvisioning.createOrUpdateFromInstallation(
                installation.installationId(),
                installation.accountId(),
                installation.accountLogin(),
                mapAccountKind(installation.accountType()),
                installation.avatarUrl(),
                selection);

        if (workspace == null) {
            log.info(
                    "Skipped repository provisioning: reason=noWorkspace, installationId={}",
                    installation.installationId());
            return;
        }

        // GitHub includes the initial repository list on "created" events with "selected"
        // repository
        // selection; materialise Repository entities and monitors for each from that webhook
        // metadata.
        if (installation.repositories() != null && !installation.repositories().isEmpty()) {
            List<RepositorySnapshot> allowedRepos = installation.repositories().stream()
                    .filter(r -> workspaceScopeFilter.isGitHubRepositoryAllowed(r.nameWithOwner()))
                    .toList();

            if (allowedRepos.size() < installation.repositories().size()) {
                log.debug(
                        "Filtered initial repositories by scope: installationId={}, allowed={}, total={}",
                        installation.installationId(),
                        allowedRepos.size(),
                        installation.repositories().size());
            }

            if (!allowedRepos.isEmpty()) {
                log.info(
                        "Adding initial repositories: installationId={}, repoCount={}",
                        installation.installationId(),
                        allowedRepos.size());
                for (RepositorySnapshot snapshot : allowedRepos) {
                    repositoryMonitorService.ensureRepositoryAndMonitorFromSnapshot(
                            installation.installationId(), snapshot);
                }
            }
        }
    }

    /**
     * One transaction holds the installation record's lock through the purge, so an adoption either commits its
     * workspace before the purge looks for it or finds no record afterwards. The inbox handler's write transaction
     * already holds it; a direct caller gets its own.
     */
    @Override
    @Transactional
    public void onInstallationDeleted(@Nullable Long installationId) {
        if (installationId == null) {
            log.warn("Skipped installation deletion: reason=nullInstallationId");
            return;
        }

        // Delegates to the full purge chain rather than a narrower stop-provider inbox/remove-monitors pair:
        // purgeWorkspace first stops the inbox consumer, then ScmWorkspacePurgeAdapter (order -200)
        // drops
        // the monitors through an orphan-guarded cascade — unlike removeAllRepositoriesFromMonitor,
        // it
        // will not delete a repository another workspace still monitors. The chain also tears down
        // Slack/Outline content, org-tier teams and organization memberships, derived
        // practice/activity
        // rows, and the Connection's stored credentials.
        // Lock the record first: an adoption that is creating this installation's workspace commits before the purge
        // looks for it, and one that has not started finds no record afterwards. A workspace deletion takes these two
        // locks in the other order; PostgreSQL then aborts one of the two, and both the inbox and the owner retry.
        installationRequests.lockForUninstall(installationId);
        installationLifecycle.purgeWorkspaceForInstallation(installationId);
        installationRequests.forgetUnadopted(installationId);

        log.info("Completed installation cleanup: installationId={}", installationId);
    }

    @Override
    public void onRepositoriesAdded(Long installationId, List<RepositorySnapshot> repositories) {
        if (installationId == null || repositories == null || repositories.isEmpty()) {
            log.debug(
                    "Skipped repositories added event: reason=missingData, installationId={}, hasRepositories={}",
                    installationId,
                    repositories != null && !repositories.isEmpty());
            return;
        }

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

    @Override
    public void onRepositoriesRemoved(Long installationId, List<RepositoryRemoval> repositories) {
        if (installationId == null || repositories == null || repositories.isEmpty()) {
            log.debug(
                    "Skipped repositories removed event: reason=missingData, installationId={}, hasRepositories={}",
                    installationId,
                    repositories != null && !repositories.isEmpty());
            return;
        }

        for (RepositoryRemoval repository : repositories) {
            repositoryMonitorService.removeRepositoryMonitorForInstallation(
                    installationId, repository.nameWithOwner(), repository.nativeId());
        }
        log.info("Handled repository removals: installationId={}, repoCount={}", installationId, repositories.size());
    }

    @Override
    public void onAccountRenamed(Long installationId, @Nullable String oldLogin, String newLogin, Instant observedAt) {
        if (installationId == null || newLogin == null || newLogin.isBlank()) {
            log.warn("Skipped account rename: reason=invalidData, installationId={}", installationId);
            return;
        }

        installationLifecycle.handleAccountRename(installationId, oldLogin, newLogin, observedAt);
    }

    @Override
    public void onInstallationSuspended(Long installationId) {
        if (installationId == null) {
            log.warn("Skipped installation suspension: reason=nullInstallationId");
            return;
        }

        installationLifecycle.suspendForInstallation(installationId);
        log.info("Suspended installation: installationId={}", installationId);
    }

    @Override
    public void onInstallationSyncRequested(Long installationId, boolean activationConfirmed) {
        if (installationId == null) {
            log.warn("Skipped installation sync: reason=nullInstallationId");
            return;
        }

        // A failed status read must neither release a pause nor delay a new workspace's first sync.
        var workspaceId = activationConfirmed
                ? installationLifecycle
                        .resumeForInstallation(installationId)
                        .filter(workspace -> workspace.getStatus() == Workspace.WorkspaceStatus.ACTIVE)
                        .map(Workspace::getId)
                : workspaces
                        .findStateByInstallationId(installationId)
                        .filter(WorkspaceSummaryQuery.WorkspaceState::active)
                        .map(WorkspaceSummaryQuery.WorkspaceState::id);
        workspaceId.ifPresent(id -> afterCommit(() -> triggerInitialSync(installationId, id)));
    }

    @Override
    public void onRepositorySelectionChanged(Long installationId, String selection) {
        if (installationId == null) {
            log.warn("Skipped repository selection change: reason=nullInstallationId");
            return;
        }

        RepositorySelection repoSelection = parseRepositorySelection(selection);
        installationLifecycle.updateRepositorySelection(installationId, repoSelection);
        log.debug("Updated repository selection: installationId={}, selection={}", installationId, repoSelection);
    }

    private void triggerInitialSync(Long installationId, Long workspaceId) {
        log.info(
                "Starting initial sync for activated installation: installationId={}, workspaceId={}",
                installationId,
                workspaceId);

        monitoringExecutor.execute(() -> {
            try {
                dataSyncTrigger.syncAllRepositories(workspaceId);
                log.info(
                        "Completed initial sync for activated installation: installationId={}, workspaceId={}",
                        installationId,
                        workspaceId);
            } catch (Exception e) {
                log.error(
                        "Failed initial sync for activated installation: installationId={}, workspaceId={}",
                        installationId,
                        workspaceId,
                        e);
            }
        });
    }

    private RepositorySelection parseRepositorySelection(String selection) {
        if ("all".equalsIgnoreCase(selection)) {
            return RepositorySelection.ALL;
        }
        return RepositorySelection.SELECTED;
    }

    private static GitHubInstallationAccountKind mapAccountKind(ProvisioningListener.AccountType type) {
        if (type == null) {
            return GitHubInstallationAccountKind.ORGANIZATION;
        }
        return switch (type) {
            case ORGANIZATION -> GitHubInstallationAccountKind.ORGANIZATION;
            case USER -> GitHubInstallationAccountKind.USER;
        };
    }
}
