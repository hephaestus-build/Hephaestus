package de.tum.cit.aet.hephaestus.work.integrations.github.installation;

import de.tum.cit.aet.hephaestus.accounts.identity.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.connections.connection.ActiveConnection.InstallationFacts;
import de.tum.cit.aet.hephaestus.connections.connection.ActiveConnections;
import de.tum.cit.aet.hephaestus.connections.contract.FirstRepository;
import de.tum.cit.aet.hephaestus.connections.contract.InstalledAccount;
import de.tum.cit.aet.hephaestus.work.integrations.github.installation.InstallationRepositoryListing.InstallationRepository;
import de.tum.cit.aet.hephaestus.work.integrations.github.organization.OrganizationService;
import de.tum.cit.aet.hephaestus.work.scm.domain.user.ErasedScmPeople;
import de.tum.cit.aet.hephaestus.work.scm.domain.user.UserRepository;
import de.tum.cit.aet.hephaestus.work.scm.workspace.InstalledRepositories;
import de.tum.cit.aet.hephaestus.work.scm.workspace.WorkspaceRepositoryMonitorService;
import de.tum.cit.aet.hephaestus.work.workspace.WorkspaceScopeFilter;
import de.tum.cit.aet.hephaestus.workspaces.spi.WorkspaceProviderAccounts;
import de.tum.cit.aet.hephaestus.workspaces.spi.WorkspaceRoots;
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
    private final WorkspaceProviderAccounts providerAccounts;
    private final OrganizationService organizations;
    private final UserRepository users;
    private final ErasedScmPeople erased;
    private final WorkspaceRepositoryMonitorService monitors;
    private final WorkspaceScopeFilter scopeFilter;

    @Override
    public Optional<Long> organizationId(long providerId, long accountId) {
        return organizations.findId(accountId, providerId);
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
                        .upsertIdentity(accountId, login, account.providerId())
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
        if (!repositories.isEmpty()) monitor(installationId, repositories);
    }

    /**
     * Follows those of the repositories that the instance's filter allows, in the workspace that uses the installation.
     */
    @Transactional
    public void add(long installationId, List<FirstRepository> repositories) {
        monitor(installationId, repositories);
    }

    private void monitor(long installationId, List<FirstRepository> repositories) {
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
                    installationId,
                    new InstallationRepository(
                            repository.id(), repository.nameWithOwner(), repository.name(), repository.isPrivate()),
                    repository.observedAt());
        }
        log.info("Added repositories to monitor: installationId={}, repoCount={}", installationId, allowed.size());
    }

    private void storeProfile(long installationId, InstalledAccount account, long accountId, String login) {
        long providerId = account.providerId();
        // An erased person's installation gets its workspace, but no mirror profile (#6185).
        if (erased.erased(providerId, accountId)) return;
        String type = switch (account.type()) {
            case ORGANIZATION -> "ORGANIZATION";
            case USER -> "USER";
        };
        // Three-step upsert (lock, free conflicts, insert) avoids uk_user_login_lower
        // violations under concurrent installs.
        users.acquireLoginLock(login, providerId);
        users.freeLoginConflicts(login, accountId, providerId);
        users.upsertUser(
                accountId,
                providerId,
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

    /** One workspace binds an organization. A person can connect another workspace, which then has none. */
    private void link(long workspaceId, long connectionId, long organizationId) {
        if (providerAccounts.organizationBound(organizationId)
                && !providerAccounts.bindsOrganization(workspaceId, organizationId)) {
            log.warn(
                    "Organization already linked to another workspace: orgId={}, workspaceId={}",
                    organizationId,
                    workspaceId);
            return;
        }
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
