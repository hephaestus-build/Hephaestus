package de.tum.cit.aet.hephaestus.work.scm.github.lifecycle;

import de.tum.cit.aet.hephaestus.accounts.auth.spi.PeopleRegistry;
import de.tum.cit.aet.hephaestus.accounts.identity.spi.IdentityProviderLookup;
import de.tum.cit.aet.hephaestus.accounts.identity.spi.IdentityProviderType;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.PersonIdentity;
import de.tum.cit.aet.hephaestus.connections.provider.github.WorkspaceSetup;
import de.tum.cit.aet.hephaestus.connections.provider.github.WorkspaceSetup.InstallationData;
import de.tum.cit.aet.hephaestus.connections.provider.github.WorkspaceSetup.OrganizationWorkspace;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.work.scm.domain.organization.Organization;
import de.tum.cit.aet.hephaestus.work.scm.domain.organization.OrganizationService;
import de.tum.cit.aet.hephaestus.work.scm.domain.user.ErasedScmPeople;
import de.tum.cit.aet.hephaestus.work.scm.domain.user.User;
import de.tum.cit.aet.hephaestus.work.scm.domain.user.UserRepository;
import de.tum.cit.aet.hephaestus.workspaces.AccountType;
import de.tum.cit.aet.hephaestus.workspaces.RepositorySelection;
import de.tum.cit.aet.hephaestus.workspaces.WorkspaceSlugService;
import de.tum.cit.aet.hephaestus.workspaces.spi.WorkspaceLocks;
import de.tum.cit.aet.hephaestus.workspaces.spi.WorkspaceProviderAccounts;
import de.tum.cit.aet.hephaestus.workspaces.spi.WorkspaceRoots;
import java.util.Objects;
import java.util.Optional;
import org.jspecify.annotations.Nullable;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/**
 * Answers which workspace has an organization, and creates or shapes the workspace of a GitHub App installation, for
 * {@code GitHubProvisioningAdapter}. For a new workspace that no admin adopted, it upserts the installation
 * account, an organization or a user, and makes a personal account the owner. Connections decides whether the
 * installation gets a workspace, and binds it afterwards. {@link GitHubInstallationLifecycle} owns the later uninstall,
 * suspension, repository-selection and rename changes.
 */
@Component
@ConditionalOnServerRole
public class GitHubInstallationProvisioning {

    private static final Logger log = LoggerFactory.getLogger(GitHubInstallationProvisioning.class);

    private final WorkspaceRoots workspaces;

    private final WorkspaceLocks workspaceLocks;
    private final WorkspaceProviderAccounts providerAccounts;
    private final UserRepository userRepository;
    private final ErasedScmPeople erased;
    private final IdentityProviderLookup identityProviders;

    private final WorkspaceSlugService workspaceSlugService;
    private final PeopleRegistry people;
    private final OrganizationService organizationService;

    public GitHubInstallationProvisioning(
            WorkspaceRoots workspaces,
            WorkspaceLocks workspaceLocks,
            WorkspaceProviderAccounts providerAccounts,
            UserRepository userRepository,
            ErasedScmPeople erased,
            IdentityProviderLookup identityProviders,
            WorkspaceSlugService workspaceSlugService,
            PeopleRegistry people,
            OrganizationService organizationService) {
        this.workspaces = workspaces;
        this.workspaceLocks = workspaceLocks;
        this.providerAccounts = providerAccounts;
        this.userRepository = userRepository;
        this.erased = erased;
        this.identityProviders = identityProviders;
        this.workspaceSlugService = workspaceSlugService;
        this.people = people;
        this.organizationService = organizationService;
    }

    /** {@link WorkspaceSetup#lockForOrganization}. */
    @Transactional(propagation = Propagation.MANDATORY)
    public Optional<OrganizationWorkspace> lockForOrganization(long accountId) {
        return organizationService
                .findId(accountId, githubProviderId())
                .flatMap(workspaceLocks::lockForNewInstallation)
                .map(GitHubInstallationProvisioning::workspaceOf);
    }

    /** {@link WorkspaceSetup#findForOrganization}. */
    @Transactional(readOnly = true)
    public Optional<OrganizationWorkspace> findForOrganization(long accountId) {
        return organizationService
                .findId(accountId, githubProviderId())
                .flatMap(providerAccounts::findHolder)
                .map(GitHubInstallationProvisioning::workspaceOf);
    }

    private static OrganizationWorkspace workspaceOf(WorkspaceLocks.OrganizationHolder holder) {
        return new OrganizationWorkspace(holder.workspaceId(), holder.purged(), holder.beingDeleted());
    }

    /** {@link WorkspaceSetup#provision}. */
    @Transactional(propagation = Propagation.MANDATORY)
    public Optional<Long> provision(
            InstallationData installation,
            @Nullable RepositorySelection selection,
            @Nullable Long existingId,
            @Nullable Long ownerAccountId) {
        Long workspaceId = existingId != null ? existingId : create(installation, ownerAccountId);
        if (workspaceId == null) return Optional.empty();

        String login = installation.accountLogin();
        if (!isBlank(login)) {
            workspaces.renameAccount(workspaceId, Objects.requireNonNull(login));
        }
        if (selection != null) {
            workspaces.selectRepositories(workspaceId, selection);
        }

        // Organization must exist before repositories are created so they get organization_id set.
        Long accountId = installation.accountId();
        if (installation.accountType() == WorkspaceSetup.AccountType.ORGANIZATION && accountId != null) {
            Organization org =
                    organizationService.upsertIdentity(accountId, Objects.requireNonNull(login), githubProviderId());
            link(workspaceId, org.getId());
        }
        return Optional.of(workspaceId);
    }

    /** One workspace binds an organization. A person can connect another workspace, which then has none. */
    private void link(long workspaceId, long organizationId) {
        if (providerAccounts.organizationBound(organizationId)
                && !providerAccounts.bindsOrganization(workspaceId, organizationId)) {
            log.warn(
                    "Organization already linked to another workspace: orgId={}, workspaceId={}",
                    organizationId,
                    workspaceId);
            return;
        }
        workspaces.linkOrganization(workspaceId, organizationId);
        log.debug("Linked organization to workspace: orgId={}, workspaceId={}", organizationId, workspaceId);
    }

    /** Stores the organization that GitHub reported, also for an installation without a workspace. */
    @Transactional(propagation = Propagation.MANDATORY)
    public void recordOrganization(InstallationData installation) {
        if (installation.accountType() != WorkspaceSetup.AccountType.ORGANIZATION) return;
        organizationService.upsertIdentity(
                Objects.requireNonNull(installation.accountId()),
                Objects.requireNonNull(installation.accountLogin()),
                githubProviderId());
    }

    /** Creates the workspace, or returns null if no owner of it can be stored. */
    private @Nullable Long create(InstallationData installation, @Nullable Long adminAccountId) {
        long installationId = installation.installationId();
        Long accountId = installation.accountId();
        String login = Objects.requireNonNull(installation.accountLogin());

        Long ownerAccountId;
        if (adminAccountId != null) {
            ownerAccountId = adminAccountId;
        } else if (accountId != null && erased.erased(githubProviderId(), accountId)) {
            // An erased person's installation gets its workspace, but no human owner and no mirror profile (#6185).
            log.info("Created workspace without a human owner: reason=erasedOwner, installationId={}", installationId);
            ownerAccountId = null;
        } else {
            Long ownerUserId = syncGitHubUserForOwnership(
                    installationId, accountId, login, installation.accountType(), installation.avatarUrl());
            if (ownerUserId == null) {
                // Likely an old or deleted installation whose owner user can no longer be resolved.
                log.warn("Skipped workspace creation, cannot sync owner user: installationId={}", installationId);
                return null;
            }
            ownerAccountId = humanAccountOf(ownerUserId);
        }

        AccountType accountType = installation.accountType() == WorkspaceSetup.AccountType.ORGANIZATION
                ? AccountType.ORG
                : AccountType.USER;
        // The desired slug may belong to another workspace. A redirect from it to the allocated slug would leak or
        // hijack that workspace, so there is none.
        String slug = workspaceSlugService.allocate(login, "install-" + installationId + "-" + login);
        workspaceSlugService.validate(slug);
        long workspaceId = workspaces
                .create(slug, login, login, accountType, ownerAccountId)
                .getId();
        log.info(
                "Created workspace from installation: workspaceId={}, installationId={}, ownerAccountId={}",
                workspaceId,
                installationId,
                ownerAccountId);
        return workspaceId;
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
     * @param accountType    the account kind (USER or ORGANIZATION)
     * @param avatarUrl      the account's avatar URL
     * @return the user ID, or null if user could not be created
     */
    private @Nullable Long syncGitHubUserForOwnership(
            long installationId,
            @Nullable Long accountId,
            String accountLogin,
            WorkspaceSetup.AccountType accountType,
            @Nullable String avatarUrl) {
        // Three-step upsert (lock, free conflicts, insert) avoids uk_user_login_lower
        // violations under concurrent installs.
        if (accountId != null) {
            String htmlUrl = "https://github.com/" + accountLogin;
            String typeStr = accountType == WorkspaceSetup.AccountType.ORGANIZATION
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
