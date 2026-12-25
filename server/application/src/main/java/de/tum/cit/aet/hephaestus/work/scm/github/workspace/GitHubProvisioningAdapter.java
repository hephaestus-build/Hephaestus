package de.tum.cit.aet.hephaestus.work.scm.github.workspace;

import de.tum.cit.aet.hephaestus.accounts.identity.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.connections.provider.github.WorkspaceSetup;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.work.scm.github.installation.InstallationRepositoryListing.InstallationRepository;
import de.tum.cit.aet.hephaestus.work.scm.github.lifecycle.GitHubInstallationLifecycle;
import de.tum.cit.aet.hephaestus.work.scm.github.lifecycle.GitHubInstallationProvisioning;
import de.tum.cit.aet.hephaestus.work.scm.workspace.WorkspaceRepositoryMonitorService;
import de.tum.cit.aet.hephaestus.work.scm.workspace.WorkspaceRepositoryMonitorService.RepositoryRemoval;
import de.tum.cit.aet.hephaestus.workspaces.RepositorySelection;
import de.tum.cit.aet.hephaestus.workspaces.WorkspaceScopeFilter;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import org.jspecify.annotations.Nullable;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;

/** Changes the workspace and the repositories of an installation, for Connections and for the GitHub events of Work. */
@Component
@ConditionalOnServerRole
public class GitHubProvisioningAdapter implements WorkspaceSetup {

    private static final Logger log = LoggerFactory.getLogger(GitHubProvisioningAdapter.class);

    private final GitHubInstallationLifecycle installationLifecycle;
    private final GitHubInstallationProvisioning installationProvisioning;
    private final WorkspaceRepositoryMonitorService repositoryMonitorService;
    private final WorkspaceScopeFilter workspaceScopeFilter;

    public GitHubProvisioningAdapter(
            GitHubInstallationLifecycle installationLifecycle,
            GitHubInstallationProvisioning installationProvisioning,
            WorkspaceRepositoryMonitorService repositoryMonitorService,
            WorkspaceScopeFilter workspaceScopeFilter) {
        this.installationLifecycle = installationLifecycle;
        this.installationProvisioning = installationProvisioning;
        this.repositoryMonitorService = repositoryMonitorService;
        this.workspaceScopeFilter = workspaceScopeFilter;
    }

    @Override
    public Optional<OrganizationWorkspace> lockForOrganization(long accountId) {
        return installationProvisioning.lockForOrganization(accountId);
    }

    @Override
    public Optional<OrganizationWorkspace> findForOrganization(long accountId) {
        return installationProvisioning.findForOrganization(accountId);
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
    public void update(InstallationData installation, String repositorySelection) {
        RepositorySelection selection = parseRepositorySelection(repositorySelection);
        installationLifecycle.updateRepositorySelection(installation.installationId(), selection);
        installationProvisioning.recordOrganization(installation);
        log.debug(
                "Updated repository selection: installationId={}, selection={}",
                installation.installationId(),
                selection);
    }

    @Override
    public void addRepositories(long installationId, List<RepositorySnapshot> repositories) {
        List<RepositorySnapshot> allowedRepos = repositories.stream()
                .filter(r -> workspaceScopeFilter.isRepositoryAllowed(r.nameWithOwner())
                        && !workspaceScopeFilter.refusesNew(r.nameWithOwner(), r.id()))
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
            repositoryMonitorService.ensureRepositoryAndMonitorFromSnapshot(
                    installationId,
                    new InstallationRepository(
                            snapshot.id(), snapshot.nameWithOwner(), snapshot.name(), snapshot.isPrivate()),
                    snapshot.observedAt());
        }
        log.info("Added repositories to monitor: installationId={}, repoCount={}", installationId, allowedRepos.size());
    }

    public void onRepositoriesRemoved(long installationId, List<RepositoryRemoval> repositories) {
        repositoryMonitorService.removeRepositoryMonitorsForInstallation(installationId, repositories);
        log.info("Handled repository removals: installationId={}, repoCount={}", installationId, repositories.size());
    }

    /** GitHub deleted the repository, so it goes from the workspace of the event, however that is connected. */
    public void onRepositoryDeleted(long workspaceId, @Nullable Long providerId, long nativeId) {
        repositoryMonitorService.removeDeletedRepository(workspaceId, IntegrationKind.GITHUB, providerId, nativeId);
    }

    public void onAccountRenamed(long installationId, @Nullable String oldLogin, String newLogin, Instant observedAt) {
        installationLifecycle.handleAccountRename(installationId, oldLogin, newLogin, observedAt);
    }

    private RepositorySelection parseRepositorySelection(String selection) {
        if ("all".equalsIgnoreCase(selection)) {
            return RepositorySelection.ALL;
        }
        return RepositorySelection.SELECTED;
    }
}
