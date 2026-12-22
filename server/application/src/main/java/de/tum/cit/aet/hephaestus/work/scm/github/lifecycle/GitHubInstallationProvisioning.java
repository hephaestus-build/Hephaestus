package de.tum.cit.aet.hephaestus.work.scm.github.lifecycle;

import de.tum.cit.aet.hephaestus.accounts.auth.spi.PeopleRegistry;
import de.tum.cit.aet.hephaestus.accounts.identity.spi.IdentityProviderLookup;
import de.tum.cit.aet.hephaestus.accounts.identity.spi.IdentityProviderType;
import de.tum.cit.aet.hephaestus.accounts.identity.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.PersonDataCopyFence;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.PersonIdentity;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionService;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.work.scm.domain.organization.Organization;
import de.tum.cit.aet.hephaestus.work.scm.domain.organization.OrganizationService;
import de.tum.cit.aet.hephaestus.work.scm.domain.user.ErasedScmPeople;
import de.tum.cit.aet.hephaestus.work.scm.domain.user.User;
import de.tum.cit.aet.hephaestus.work.scm.domain.user.UserRepository;
import de.tum.cit.aet.hephaestus.work.scm.github.app.GitHubAppTokenService;
import de.tum.cit.aet.hephaestus.work.scm.github.installation.adoption.GitHubInstallationAccountKind;
import de.tum.cit.aet.hephaestus.work.scm.github.installation.adoption.GitHubInstallationRequests;
import de.tum.cit.aet.hephaestus.workspaces.AccountType;
import de.tum.cit.aet.hephaestus.workspaces.RepositorySelection;
import de.tum.cit.aet.hephaestus.workspaces.Workspace;
import de.tum.cit.aet.hephaestus.workspaces.WorkspaceSlugService;
import de.tum.cit.aet.hephaestus.workspaces.spi.WorkspaceLocks;
import de.tum.cit.aet.hephaestus.workspaces.spi.WorkspaceRoots;
import java.util.Objects;
import org.jspecify.annotations.Nullable;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/**
 * Creates, links or adopts the workspace of a GitHub App installation, for {@code GitHubWorkspaceProvisioningAdapter}
 * webhook events, {@code GitHubInstallationReconciler} reconciliation and an instance admin's adoption. For a new
 * workspace that no admin adopted, it upserts the installation account, an organization or a user, and makes a
 * personal account the owner. It also links the organization and binds the installation's GitHub App connection. {@link GitHubInstallationLifecycle} owns the later uninstall, suspension,
 * repository-selection and rename changes.
 */
@Component
@ConditionalOnServerRole
public class GitHubInstallationProvisioning {

    private static final Logger log = LoggerFactory.getLogger(GitHubInstallationProvisioning.class);

    private final WorkspaceRoots workspaces;

    private final WorkspaceLocks workspaceLocks;
    private final UserRepository userRepository;
    private final ErasedScmPeople erased;
    private final IdentityProviderLookup identityProviders;

    private final WorkspaceSlugService workspaceSlugService;
    private final PeopleRegistry people;

    private final GitHubAppTokenService gitHubAppTokenService;
    private final OrganizationService organizationService;
    private final ConnectionService connectionService;
    private final GitHubInstallationRequests installationRequests;
    private final PersonDataCopyFence copies;

    public GitHubInstallationProvisioning(
            WorkspaceRoots workspaces,
            WorkspaceLocks workspaceLocks,
            UserRepository userRepository,
            ErasedScmPeople erased,
            IdentityProviderLookup identityProviders,
            WorkspaceSlugService workspaceSlugService,
            PeopleRegistry people,
            GitHubAppTokenService gitHubAppTokenService,
            OrganizationService organizationService,
            ConnectionService connectionService,
            GitHubInstallationRequests installationRequests,
            PersonDataCopyFence copies) {
        this.workspaces = workspaces;
        this.workspaceLocks = workspaceLocks;
        this.userRepository = userRepository;
        this.erased = erased;
        this.identityProviders = identityProviders;
        this.workspaceSlugService = workspaceSlugService;
        this.people = people;
        this.gitHubAppTokenService = gitHubAppTokenService;
        this.organizationService = organizationService;
        this.connectionService = connectionService;
        this.installationRequests = installationRequests;
        this.copies = copies;
    }

    /**
     * Creates or updates a workspace from a GitHub App installation with full account info.
     *
     * @param installationId      the GitHub App installation ID
     * @param accountId           the GitHub account database ID
     * @param accountLogin        the GitHub account login (organization or user)
     * @param accountKind         the account kind (USER or ORGANIZATION)
     * @param avatarUrl           the account's avatar URL
     * @param repositorySelection the repository selection mode (ALL or SELECTED)
     * @return the created or updated workspace, or null for an installation that starts no synchronization, such as one
     *     that an admin disconnected. A workspace that runs on a stored token is returned unchanged
     */
    @Transactional
    public @Nullable Workspace createOrUpdateFromInstallation(
            long installationId,
            @Nullable Long accountId,
            @Nullable String accountLogin,
            GitHubInstallationAccountKind accountKind,
            @Nullable String avatarUrl,
            @Nullable RepositorySelection repositorySelection) {
        return createOrUpdateFromInstallationInternal(
                installationId, accountId, accountLogin, accountKind, avatarUrl, repositorySelection, null);
    }

    /** The account that GitHub confirmed an installation is on. */
    public record InstallationAccount(
            long id,
            String login,
            GitHubInstallationAccountKind kind,
            @Nullable String avatarUrl) {}

    /**
     * An instance admin adopts an installation that GitHub has just confirmed: it joins the workspace that the
     * installation already has, or creates one with the admin as its owner.
     *
     * @return the workspace, or null if the installation cannot have one, such as a purged workspace's organization, or
     *     if its workspace's connection waits for a person to connect it again
     */
    @Transactional(propagation = Propagation.MANDATORY)
    public @Nullable Workspace adoptInstallation(
            long installationId,
            InstallationAccount account,
            RepositorySelection repositorySelection,
            long adminAccountId) {
        return createOrUpdateFromInstallationInternal(
                installationId,
                account.id(),
                account.login(),
                account.kind(),
                account.avatarUrl(),
                repositorySelection,
                adminAccountId);
    }

    private @Nullable Workspace createOrUpdateFromInstallationInternal(
            long installationId,
            @Nullable Long accountId,
            @Nullable String accountLogin,
            GitHubInstallationAccountKind accountKind,
            @Nullable String avatarUrl,
            @Nullable RepositorySelection repositorySelection,
            @Nullable Long adminAccountId) {
        // Check suspension before any reactivation logic: replayed provider inbox "created" events
        // must not reactivate a suspended workspace and re-trigger failed repository syncs.
        if (gitHubAppTokenService.isInstallationMarkedSuspended(installationId)) {
            log.info("Skipped workspace reactivation: reason=installationSuspended, installationId={}", installationId);
            return null;
        }

        // An erasure takes the copy fence and then the person's identity. The connection below takes the copy fence,
        // and a personal account's owner takes their identity, so take the copy fence before either (#6190).
        copies.holdForCapture();
        boolean recordable = installationRequests.hold(installationId, accountId, accountKind);
        Workspace workspace = workspaceLocks.lockByInstallation(installationId).orElse(null);
        if (workspace != null && workspace.getStatus() == Workspace.WorkspaceStatus.PURGED) {
            log.info("Skipped installation event for purged workspace: installationId={}", installationId);
            return null;
        }
        if (workspace != null && installationRequests.awaitsPerson(workspace.getId(), installationId)) {
            // A connection that ended before Hephaestus recorded bound installations gets its record here.
            if (recordable) installationRequests.recordBound(installationId, accountId, accountKind, workspace.getId());
            log.info("Skipped installation event: reason=awaitsPerson, installationId={}", installationId);
            return null;
        }

        // A login is not unique and a personal account's workspace cannot prove its owner, so only an
        // organization's immutable id finds the workspace that the installation joins.
        if (workspace == null && accountKind == GitHubInstallationAccountKind.ORGANIZATION && accountId != null) {
            Workspace existing = organizationService
                    .findId(accountId, githubProviderId())
                    .flatMap(workspaceLocks::lockForNewInstallation)
                    .orElse(null);
            if (existing != null && existing.getStatus() == Workspace.WorkspaceStatus.PURGED) {
                log.info(
                        "Skipped installation event for purged organization workspace: workspaceId={}, installationId={}",
                        existing.getId(),
                        installationId);
                return null;
            }

            if (existing != null) {
                boolean isPatWorkspace = connectionService
                        .findActiveGitHubPatConfig(existing.getId())
                        .isPresent();
                // Only a PAT workspace runs on a stored token; an App row's blob is not read here.
                boolean hasPatToken = isPatWorkspace
                        && connectionService
                                .findActiveBearerToken(existing.getId(), IntegrationKind.GITHUB)
                                .map(b -> b.token() != null && !b.token().isBlank())
                                .orElse(false);

                if (hasPatToken) {
                    log.info(
                            "Skipped GitHub App installation linking, PAT workspace has stored token: workspaceId={}, installationId={}",
                            existing.getId(),
                            installationId);
                    return existing;
                }

                log.info(
                        isPatWorkspace
                                ? "Promoted PAT workspace to GitHub App, no PAT token stored: workspaceId={}, installationId={}"
                                : "Linked existing workspace to installation: workspaceId={}, installationId={}",
                        existing.getId(),
                        installationId);
                workspace = existing;
            }
        }

        if (workspace == null) {
            if (isBlank(accountLogin)) {
                throw new IllegalArgumentException(
                        "Cannot create workspace from installation " + installationId + " without accountLogin.");
            }
            String login = Objects.requireNonNull(accountLogin);

            if (adminAccountId == null && installationRequests.isDecided(installationId)) {
                // The installation had its one workspace, which is gone now, or an instance admin declined it.
                log.info("Skipped workspace creation: reason=alreadyDecided, installationId={}", installationId);
                return null;
            }
            if (adminAccountId == null
                    && (installationRequests.requiresApproval()
                            || installationRequests.belongsToDisconnectedWorkspace(accountId, accountKind))) {
                installationRequests.recordPending(installationId, accountId, login, accountKind);
                log.info("Installation awaits a person: installationId={}", installationId);
                return null;
            }

            Long ownerAccountId;
            if (adminAccountId != null) {
                ownerAccountId = adminAccountId;
            } else if (accountId != null && erased.erased(githubProviderId(), accountId)) {
                // An erased person's installation gets its workspace, but no human owner and no mirror profile (#6185).
                log.info(
                        "Created workspace without a human owner: reason=erasedOwner, installationId={}",
                        installationId);
                ownerAccountId = null;
            } else {
                Long ownerUserId = syncGitHubUserForOwnership(installationId, accountId, login, accountKind, avatarUrl);
                if (ownerUserId == null) {
                    // Likely an old or deleted installation whose owner user can no longer be resolved.
                    log.warn("Skipped workspace creation, cannot sync owner user: installationId={}", installationId);
                    return null;
                }
                ownerAccountId = humanAccountOf(ownerUserId);
            }

            AccountType wsAccountType =
                    accountKind == GitHubInstallationAccountKind.ORGANIZATION ? AccountType.ORG : AccountType.USER;

            String availableSlug = workspaceSlugService.allocate(login, "install-" + installationId + "-" + login);

            // Do NOT redirect the desired slug to the allocated slug: the desired slug may
            // belong to another workspace, and redirecting would leak or hijack it. Callers
            // must surface the allocated slug to the user instead.
            workspace = createWorkspace(availableSlug, login, login, wsAccountType, ownerAccountId);
            log.info(
                    "Created workspace from installation: workspaceId={}, installationId={}, ownerAccountId={}",
                    workspace.getId(),
                    installationId,
                    ownerAccountId);
        }

        long workspaceId = workspace.getId();
        if (!isBlank(accountLogin)) {
            workspaces.renameAccount(workspaceId, Objects.requireNonNull(accountLogin));
        }

        if (repositorySelection != null) {
            workspaces.selectRepositories(workspaceId, repositorySelection);
        }

        // Organization must exist before repositories are created so they get organization_id set.
        if (accountKind == GitHubInstallationAccountKind.ORGANIZATION && accountId != null) {
            Organization org = organizationService.upsertIdentity(
                    accountId, Objects.requireNonNull(accountLogin), githubProviderId());
            workspaces.linkOrganization(workspaceId, org.getId());
            log.debug("Linked organization to workspace: orgId={}, workspaceId={}", org.getId(), workspaceId);
        }

        // upsertGitHubAppConnection retires any non-matching GITHUB connection on this workspace
        // (PAT or stale App) and reuses or creates the App row.
        connectionService.upsertGitHubAppConnection(
                workspace,
                gitHubAppTokenService.getConfiguredAppId(),
                installationId,
                accountLogin,
                "install-bind-" + installationId);
        if (recordable) installationRequests.recordBound(installationId, accountId, accountKind, workspaceId);

        return workspace;
    }

    private Workspace createWorkspace(
            String slug,
            String displayName,
            String accountLogin,
            AccountType accountType,
            @Nullable Long ownerAccountId) {
        workspaceSlugService.validate(slug);

        return workspaces.create(slug, displayName, accountLogin, accountType, ownerAccountId);
    }

    /**
     * The account of a personal installation's GitHub user. An organization has no human owner account, and neither has
     * a person whose identity an erasure restricts or whose account is being erased.
     */
    private @Nullable Long humanAccountOf(Long userId) {
        User owner = userRepository.findById(userId).orElseThrow();
        if (owner.getType() != User.Type.USER) {
            return null;
        }
        var identity = new PersonIdentity(owner.getProviderId(), Long.toString(owner.getNativeId()), null);
        return people.ensureHuman(identity, owner.getName() == null ? owner.getLogin() : owner.getName())
                .account()
                .orElse(null);
    }

    /**
     * Upserts the installation account by its immutable GitHub identity; login is only profile metadata.
     *
     * @param installationId the GitHub App installation ID
     * @param accountId      the GitHub account database ID
     * @param accountLogin   the GitHub account login
     * @param accountKind    the account kind (USER or ORGANIZATION)
     * @param avatarUrl      the account's avatar URL
     * @return the user ID, or null if user could not be created
     */
    private @Nullable Long syncGitHubUserForOwnership(
            long installationId,
            @Nullable Long accountId,
            String accountLogin,
            GitHubInstallationAccountKind accountKind,
            @Nullable String avatarUrl) {
        // Three-step upsert (lock, free conflicts, insert) avoids uk_user_login_lower
        // violations under concurrent installs.
        if (accountId != null) {
            String htmlUrl = "https://github.com/" + accountLogin;
            String typeStr = accountKind == GitHubInstallationAccountKind.ORGANIZATION
                    ? User.Type.ORGANIZATION.name()
                    : User.Type.USER.name();

            long providerId = githubProviderId();

            userRepository.acquireLoginLock(accountLogin, providerId);
            userRepository.freeLoginConflicts(accountLogin, accountId, providerId);
            userRepository.upsertUser(
                    accountId,
                    providerId,
                    accountLogin,
                    accountLogin, // Use login as fallback name
                    avatarUrl != null ? avatarUrl : "",
                    htmlUrl,
                    typeStr,
                    null, // email
                    null, // createdAt
                    null // updatedAt
                    );
            log.info(
                    "Upserted user for workspace ownership: nativeId={}, userType={}, installationId={}",
                    accountId,
                    typeStr,
                    installationId);
            // upsertUser is a native INSERT that doesn't return the generated id; re-fetch for the
            // PK.
            return userRepository
                    .findByNativeIdAndProviderId(accountId, providerId)
                    .map(User::getId)
                    .orElseThrow(() ->
                            new IllegalStateException("Installation account was not found after its identity upsert"));
        }

        log.warn("Skipped user creation: reason=missingAccountId, installationId={}", installationId);
        return null;
    }

    private long githubProviderId() {
        return identityProviders
                .findId(IdentityProviderType.GITHUB, "https://github.com")
                .orElseThrow(() -> new IllegalStateException("IdentityProvider for GitHub not found"));
    }

    private boolean isBlank(@Nullable String value) {
        return value == null || value.isBlank();
    }
}
