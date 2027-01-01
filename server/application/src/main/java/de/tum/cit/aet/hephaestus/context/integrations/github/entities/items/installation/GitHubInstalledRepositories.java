package de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.installation;

import de.tum.cit.aet.hephaestus.accounts.identities.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.context.connections.connection.ActiveConnection.InstallationFacts;
import de.tum.cit.aet.hephaestus.context.connections.connection.ActiveConnections;
import de.tum.cit.aet.hephaestus.context.connections.contract.FirstRepository;
import de.tum.cit.aet.hephaestus.context.connections.contract.InstalledAccount;
import de.tum.cit.aet.hephaestus.context.entities.items.scm.domain.user.ErasedScmPeople;
import de.tum.cit.aet.hephaestus.context.entities.items.scm.domain.user.ProviderUserRepository;
import de.tum.cit.aet.hephaestus.context.entities.items.scm.workspace.InstalledRepositories;
import de.tum.cit.aet.hephaestus.context.entities.items.scm.workspace.WorkspaceRepositoryMonitorService;
import de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.installation.InstallationRepositoryListing.InstallationRepository;
import de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.organization.OrganizationService;
import de.tum.cit.aet.hephaestus.context.queries.workspace.WorkspaceScopeFilter;
import de.tum.cit.aet.hephaestus.organizations.workspaces.spi.WorkspaceRoots;
import java.util.List;
import java.util.Optional;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.dao.support.DataAccessUtils;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/** Stores the account of a GitHub App installation, and follows the repositories that the installation reaches. */
@Component
@RequiredArgsConstructor
public class GitHubInstalledRepositories implements InstalledRepositories {

    private static final Logger log = LoggerFactory.getLogger(GitHubInstalledRepositories.class);

    private final ActiveConnections sources;
    private final WorkspaceRoots workspaces;
    private final OrganizationService organizations;
    private final ProviderUserRepository users;
    private final ErasedScmPeople erased;
    private final WorkspaceRepositoryMonitorService monitors;
    private final WorkspaceScopeFilter scopeFilter;

    @Override
    public Optional<Long> organizationId(long serverId, long accountId) {
        return organizations.findId(accountId, serverId);
    }

    @Override
    @Transactional(propagation = Propagation.MANDATORY)
    public void follow(
            long installationId,
            InstalledAccount account,
            @Nullable Long workspaceId,
            boolean storesProfile,
            List<FirstRepository> repositories) {
        Long accountId = account.id();
        String login = account.login();
        if (accountId != null && login != null && !login.isBlank()) {
            if (storesProfile) storeProfile(installationId, account, accountId, login);
            // Organization must exist before repositories are created so they get organization_id set.
            if (account.type() == InstalledAccount.Type.ORGANIZATION) {
                long organizationId = organizations
                        .upsertIdentity(accountId, login, account.serverId())
                        .getId();
                if (workspaceId != null) {
                    DataAccessUtils.optionalResult(sources.activeSources(workspaceId).stream()
                                    .filter(source -> IntegrationKind.GITHUB.equals(source.kind()))
                                    .filter(source -> InstallationFacts.installationOf(source)
                                            .filter(id -> id == installationId)
                                            .isPresent()))
                            .ifPresent(source -> link(workspaceId, source.connectionId(), organizationId));
                }
            }
        } else {
            log.warn("Skipped the account of the installation: reason=noIdOrLogin, installationId={}", installationId);
        }
        if (workspaceId != null && !repositories.isEmpty()) {
            DataAccessUtils.optionalResult(sources.activeSources(workspaceId).stream()
                            .filter(source ->
                                    InstallationFacts.installationOf(source).equals(Optional.of(installationId))))
                    .ifPresent(source -> monitor(workspaceId, source.connectionId(), installationId, repositories));
        }
    }

    /**
     * Follows those of the repositories that the instance's filter allows, in the workspace that uses the installation.
     */
    @Transactional
    public void add(long workspaceId, long connectionId, long installationId, List<FirstRepository> repositories) {
        monitor(workspaceId, connectionId, installationId, repositories);
    }

    private void monitor(long workspaceId, long connectionId, long installationId, List<FirstRepository> repositories) {
        var allowed = repositories.stream()
                .filter(repository -> scopeFilter.isRepositoryAllowed(repository.nameWithOwner())
                        && !scopeFilter.refusesNew(repository.nameWithOwner(), repository.id()))
                .toList();
        if (allowed.size() < repositories.size()) {
            log.debug(
                    "Filtered repositories by scope: installationId={}, allowed={}, total={}",
                    installationId,
                    allowed.size(),
                    repositories.size());
        }
        if (allowed.isEmpty()) {
            log.debug("No repositories to add after filtering: installationId={}", installationId);
            return;
        }
        for (var repository : allowed) {
            monitors.ensureRepositoryAndMonitorFromSnapshot(
                    workspaceId,
                    connectionId,
                    installationId,
                    new InstallationRepository(
                            repository.id(), repository.nameWithOwner(), repository.name(), repository.isPrivate()),
                    repository.observedAt());
        }
        log.info("Added repositories to monitor: installationId={}, repoCount={}", installationId, allowed.size());
    }

    private void storeProfile(long installationId, InstalledAccount account, long accountId, String login) {
        long serverId = account.serverId();
        // An erased person's installation gets its workspace, but no mirror profile (#6185).
        if (erased.erased(serverId, accountId)) return;
        String type = switch (account.type()) {
            case ORGANIZATION -> "ORGANIZATION";
            case USER -> "USER";
        };
        // Three-step upsert (lock, free conflicts, insert) avoids uk_provider_user_login
        // violations under concurrent installs.
        users.acquireLoginLock(login, serverId);
        users.freeLoginConflicts(login, accountId, serverId);
        users.upsertUser(
                accountId,
                serverId,
                login,
                login, // Use login as fallback name
                account.avatarUrl() != null ? account.avatarUrl() : "",
                "https://github.com/" + login,
                type,
                null, // email
                null, // createdAt
                null // updatedAt
                );
        log.info(
                "Upserted user of the installation: nativeId={}, userType={}, installationId={}",
                accountId,
                type,
                installationId);
    }

    private void link(long workspaceId, long connectionId, long organizationId) {
        if (!workspaces.linkOrganization(workspaceId, connectionId, organizationId)) {
            log.info(
                    "Skipped organization link: reason=workspaceTakesNoLink, orgId={}, workspaceId={}",
                    organizationId,
                    workspaceId);
            return;
        }
        log.debug("Linked organization to workspace: orgId={}, workspaceId={}", organizationId, workspaceId);
    }
}
