package de.tum.cit.aet.hephaestus.connections.integrations.github.installation;

import de.tum.cit.aet.hephaestus.accounts.auth.spi.AccountIdentityQuery;
import de.tum.cit.aet.hephaestus.accounts.auth.spi.GitProviderRegistry;
import de.tum.cit.aet.hephaestus.accounts.identity.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.PersonDataCopyFence;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.PersonIdentity;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.Removals;
import de.tum.cit.aet.hephaestus.connections.connection.StoredConnectionQuery;
import de.tum.cit.aet.hephaestus.connections.connection.oauth.OpenConnectAttempts;
import de.tum.cit.aet.hephaestus.connections.inbox.ProviderEventReceiver;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.platform.tenancy.OrganizationContext;
import de.tum.cit.aet.hephaestus.platform.tenancy.OrganizationJobs;
import de.tum.cit.aet.hephaestus.workspaces.Workspace.WorkspaceStatus;
import de.tum.cit.aet.hephaestus.workspaces.WorkspaceProperties;
import de.tum.cit.aet.hephaestus.workspaces.spi.AccountWorkspaces;
import de.tum.cit.aet.hephaestus.workspaces.spi.WorkspaceMemberships;
import de.tum.cit.aet.hephaestus.workspaces.spi.WorkspaceSummaryQuery;
import de.tum.cit.aet.hephaestus.workspaces.spi.WorkspaceSummaryQuery.WorkspaceState;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.function.LongFunction;
import org.jspecify.annotations.Nullable;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.data.domain.Limit;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

/**
 * Decides whether a GitHub App installation without a workspace may get one now, and records it when it may not. Under
 * {@code ADMIN_ONLY} only an instance admin's adoption creates a workspace. While someone connects a workspace to GitHub,
 * the installation can be theirs, so it waits for their callback or for {@link GitHubPendingInstallationJob}. It also
 * records which workspace uses an installation, and decides whether an installation waits for a person to connect
 * it again.
 */
@Service
@ConditionalOnServerRole
public class GitHubInstallations implements ProviderEventReceiver.InstallationOwner {
    private final OrganizationJobs organizations;

    @Override
    public IntegrationKind kind() {
        return IntegrationKind.GITHUB;
    }

    @Override
    public Optional<OrganizationContext> find(String installationId) {
        return requests.organization(Long.parseLong(installationId))
                .map(id -> organizations
                        .active(id)
                        .orElseThrow(() -> new IllegalStateException("The installation's organization is inactive")));
    }

    @Transactional(propagation = Propagation.MANDATORY)
    public void pending(long id, @Nullable Long accountId, @Nullable String login, GitHubAccountType type) {
        requests.lock(id);
        // The verified return can finish before the first webhook gets this lock.
        if (requests.organization(id).isPresent()) return;
        // GitHub has not identified the organization whose personal-data rules would apply.
        boolean personal = type == GitHubAccountType.USER;
        requests.recordPending(id, personal ? null : accountId, personal ? null : login, type.name());
    }

    private static final Logger log = LoggerFactory.getLogger(GitHubInstallations.class);
    static final String GITHUB_SERVER_URL = "https://github.com";

    private final GitHubInstallationRepository requests;
    private final WorkspaceProperties workspaceProperties;
    private final GitProviderRegistry providers;
    private final Removals removals;
    private final PersonDataCopyFence copies;
    private final AccountWorkspaces accountWorkspaces;
    private final StoredConnectionQuery connections;
    private final OpenConnectAttempts attempts;
    private final WorkspaceSummaryQuery workspaces;
    private final WorkspaceMemberships memberships;
    private final AccountIdentityQuery identities;

    public GitHubInstallations(
            GitHubInstallationRepository requests,
            WorkspaceProperties workspaceProperties,
            GitProviderRegistry providers,
            Removals removals,
            PersonDataCopyFence copies,
            AccountWorkspaces accountWorkspaces,
            StoredConnectionQuery connections,
            OpenConnectAttempts attempts,
            WorkspaceSummaryQuery workspaces,
            WorkspaceMemberships memberships,
            AccountIdentityQuery identities,
            OrganizationJobs organizations) {
        this.organizations = organizations;
        this.requests = requests;
        this.workspaceProperties = workspaceProperties;
        this.providers = providers;
        this.removals = removals;
        this.copies = copies;
        this.accountWorkspaces = accountWorkspaces;
        this.connections = connections;
        this.attempts = attempts;
        this.workspaces = workspaces;
        this.memberships = memberships;
        this.identities = identities;
    }

    /** Whether a new installation waits for an instance admin instead of creating its workspace. */
    public boolean requiresApproval() {
        return workspaceProperties.creationPolicy() == WorkspaceProperties.CreationPolicy.ADMIN_ONLY;
    }

    /** Whether someone on the instance is connecting a workspace to GitHub. GitHub does not say which installation is theirs. */
    public boolean isSomeoneConnecting() {
        return attempts.exist(IntegrationKind.GITHUB);
    }

    /**
     * Whether an installation that waits still needs a person after every connect attempt ended: an admin disconnected
     * GitHub in its workspace, or an instance admin approves its new one.
     */
    @Transactional(propagation = Propagation.MANDATORY)
    public boolean needsPerson(@Nullable Long accountId, GitHubAccountType kind) {
        if (isDisconnected(accountId, kind)) return true;
        if (!requiresApproval()) return false;
        return kind != GitHubAccountType.USER
                || accountId == null
                || joined(accountId, workspaces::findStateForUpdate).isEmpty();
    }

    /** Whether the workspace's connection to the installation waits for a person to connect it again. */
    @Transactional(propagation = Propagation.MANDATORY)
    public boolean awaitsPerson(long workspaceId, long installationId) {
        return waits(workspaceId, installationId);
    }

    private boolean waits(long workspaceId, long installationId) {
        String account = Long.toString(installationId);
        return connections.findAll(workspaceId, IntegrationKind.GITHUB).stream()
                .anyMatch(connection -> !connection.active()
                        && account.equals(connection.config().providerAccountId()));
    }

    /**
     * {@link #hold(long)} for a caller that may record the account. A personal account's person-data write fence comes
     * first, as an erasure takes it.
     *
     * @return whether Hephaestus may record the account
     */
    @Transactional(propagation = Propagation.MANDATORY)
    public boolean hold(long installationId, @Nullable Long accountId, GitHubAccountType kind) {
        boolean admitted = admitAccount(accountId, kind);
        requests.lock(installationId);
        return admitted && accountId != null;
    }

    /**
     * Holds the installation until the caller's transaction ends, so that a webhook, a person's connection or claim, an
     * adoption, an uninstall and a server start see each other's result. A caller that needs the copy fence takes it
     * first. The caller holds no workspace or connection row.
     */
    @Transactional(propagation = Propagation.MANDATORY)
    public void hold(long installationId) {
        requests.lock(installationId);
    }

    /** Records the workspace of an installation, so that it is known after a disconnect. The caller holds both. */
    @Transactional(propagation = Propagation.MANDATORY)
    public void recordBound(long installationId, @Nullable Long accountId, GitHubAccountType kind, long workspaceId) {
        if (!requests.recordBound(installationId, Objects.requireNonNull(accountId), kind.name(), workspaceId))
            throw new IllegalStateException("The GitHub installation does not match this workspace connection");
    }

    /**
     * Whether an admin disconnected GitHub in the account's latest workspace. A new installation of the
     * account then waits for a person. The account matches by its immutable ID and kind, never by its login. A workspace
     * that GitHub's uninstall closed does not count: no person of it decided to end the connection. One that an owner
     * deletes does not count either: its deletion ends the connection, and nobody can connect it again.
     */
    @Transactional(propagation = Propagation.MANDATORY)
    public boolean belongsToDisconnectedWorkspace(@Nullable Long accountId, GitHubAccountType kind) {
        return isDisconnected(accountId, kind);
    }

    private boolean isDisconnected(@Nullable Long accountId, GitHubAccountType kind) {
        if (accountId == null) return false;
        return requests.findBoundByAccount(accountId, kind, Limit.of(1)).stream()
                .anyMatch(latest -> {
                    long workspaceId = Objects.requireNonNull(latest.getWorkspaceId());
                    return !isClosed(workspaceId)
                            && !isBeingDeleted(workspaceId)
                            && waits(workspaceId, latest.getInstallationId());
                });
    }

    /**
     * The workspace that a new installation of the personal account joins, locked. GitHub permits one installation of
     * the App on an account, so the new one replaces the one before it. A workspace that the uninstall closed is still
     * closed: {@link #reopen}.
     *
     * <p>Empty when an admin disconnected the earlier installation, which only a person connects again. Also empty while
     * an owner's deletion of the workspace runs, because it would uninstall the new installation too.
     */
    @Transactional(propagation = Propagation.MANDATORY)
    public Optional<Long> lockWorkspaceOfPerson(long accountId) {
        return joined(accountId, workspaces::findStateForUpdate);
    }

    /** Whether {@link #lockWorkspaceOfPerson} would find a workspace now. It locks nothing. */
    @Transactional(propagation = Propagation.MANDATORY)
    public boolean joinsWorkspaceOfPerson(long accountId) {
        return joined(accountId, workspaces::findState).isPresent();
    }

    private Optional<Long> joined(long accountId, LongFunction<Optional<WorkspaceState>> state) {
        GitHubInstallation earlier = latestOfPerson(accountId).orElse(null);
        if (earlier == null) return Optional.empty();
        long workspaceId = Objects.requireNonNull(earlier.getWorkspaceId());
        boolean joins = state.apply(workspaceId)
                        .filter(workspace -> !WorkspaceStatus.PURGED.name().equals(workspace.status()))
                        .isPresent()
                && !isBeingDeleted(workspaceId)
                && onlyAccount(workspaceId).isPresent()
                && !hasLeft(workspaceId, accountId)
                && (isClosed(workspaceId) || !waits(workspaceId, earlier.getInstallationId()));
        return joins ? Optional.of(workspaceId) : Optional.empty();
    }

    /** Reopens the workspace if an uninstall closed it. The caller holds it and binds an installation to it. */
    @Transactional(propagation = Propagation.MANDATORY)
    public void reopen(long workspaceId) {
        accountWorkspaces.reopen(workspaceId);
    }

    /**
     * The personal account whose new installation reopens this closed workspace ({@link #lockWorkspaceOfPerson}). After
     * an instance admin declined that installation, only its adoption does.
     */
    @Transactional(readOnly = true)
    public Optional<Long> findReopeningPerson(long workspaceId) {
        return onlyAccount(workspaceId)
                .filter(accountId -> latestOfPerson(accountId)
                                .map(GitHubInstallation::getWorkspaceId)
                                .filter(latest -> latest == workspaceId)
                                .isPresent()
                        && !isBeingDeleted(workspaceId)
                        && !hasLeft(workspaceId, accountId));
    }

    private boolean isClosed(long workspaceId) {
        return accountWorkspaces
                .find(workspaceId)
                .filter(AccountWorkspaces.State::closed)
                .isPresent();
    }

    private boolean isBeingDeleted(long workspaceId) {
        return accountWorkspaces
                .find(workspaceId)
                .filter(AccountWorkspaces.State::beingDeleted)
                .isPresent();
    }

    private Optional<GitHubInstallation> latestOfPerson(long accountId) {
        return requests.findBoundByAccount(accountId, GitHubAccountType.USER, Limit.of(1)).stream()
                .findFirst();
    }

    /**
     * The account of the workspace's installations. A workspace keeps its account, but an earlier version let an admin
     * connect it to another one. If the records name two accounts, the workspace can hold the work of both, so it opens
     * to neither by itself.
     */
    private Optional<Long> onlyAccount(long workspaceId) {
        List<@Nullable Long> accounts = requests.findAccountIds(workspaceId);
        return accounts.size() == 1 ? Optional.ofNullable(accounts.getFirst()) : Optional.empty();
    }

    /** Whether the person of the GitHub account was a member of the workspace and is none now. */
    private boolean hasLeft(long workspaceId, long gitHubAccountId) {
        return identities
                .resolveHolderAccountId(
                        gitHubProviderId(), Long.toString(gitHubAccountId), PersonIdentity.providerTeamId(null))
                .filter(account -> memberships.hasMembership(workspaceId, account)
                        && memberships.activeRole(workspaceId, account).isEmpty())
                .isPresent();
    }

    /** An installation that got a workspace never gets another from an event, and a declined one gets none. */
    @Transactional(propagation = Propagation.MANDATORY)
    public boolean isDecided(long installationId) {
        return requests.findStatus(installationId)
                .filter(status -> status != GitHubInstallationStatus.PENDING)
                .isPresent();
    }

    /**
     * Records the installation for an instance admin, once. A personal account's login is personal data, so a
     * person whose data Hephaestus no longer processes is not recorded.
     *
     * @return whether the installation is recorded
     */
    @Transactional(propagation = Propagation.MANDATORY)
    public boolean recordPending(
            long installationId, @Nullable Long accountId, String accountLogin, GitHubAccountType kind) {
        if (!admitAccount(accountId, kind)) {
            log.info("Skipped installation record: reason=accountNotAdmitted, installationId={}", installationId);
            return false;
        }
        requests.recordPending(installationId, accountId, accountLogin, kind.name());
        return true;
    }

    /**
     * Admits an adoption: holds the copy fence, and for a personal account its person-data write fence, until the
     * caller's transaction ends. An erasure takes the copy fence and then the account's fence, and provisioning takes
     * the copy fence later in the adoption, so the adoption takes it first (#6190). A record without an adoption takes
     * no copy fence, so it does not wait for an erasure's whole pass.
     */
    boolean admit(@Nullable Long accountId, GitHubAccountType kind) {
        copies.holdForCapture();
        return admitAccount(accountId, kind);
    }

    /** Holds a personal account's person-data write fence until the caller's transaction ends. */
    private boolean admitAccount(@Nullable Long accountId, GitHubAccountType kind) {
        if (kind == GitHubAccountType.ORGANIZATION) {
            return true;
        }
        if (accountId == null) {
            return false;
        }
        return removals.holdForWrite(List.of(new PersonIdentity(gitHubProviderId(), accountId.toString(), null)));
    }

    long gitHubProviderId() {
        return providers
                .findProviderId("GITHUB", GITHUB_SERVER_URL)
                .orElseThrow(() -> new IllegalStateException("GitHub is not set up on this instance."));
    }

    /**
     * The allowed-organizations filter limits what Hephaestus syncs, not what an instance admin can see: an installation
     * that it filters out and that has no workspace still waits for the admin's decision.
     */
    @Transactional
    public void recordFiltered(
            long installationId, @Nullable Long accountId, String accountLogin, GitHubAccountType kind) {
        if (!requiresApproval() || !admitAccount(accountId, kind)) return;
        // A person can be connecting the installation: look for its workspace after they finished.
        requests.lock(installationId);
        if (connections.findInstallationWorkspaceId(installationId).isEmpty()) {
            requests.recordPending(installationId, accountId, accountLogin, kind.name());
        }
    }

    static ResponseStatusException accountNotProcessed() {
        return new ResponseStatusException(
                HttpStatus.CONFLICT, "Hephaestus no longer processes the personal data of this GitHub account.");
    }

    /** The decision on an installation, if Hephaestus recorded it. */
    @Transactional(propagation = Propagation.MANDATORY)
    public Optional<GitHubInstallationStatus> status(long installationId) {
        return requests.findStatus(installationId);
    }

    /** GitHub's ID of the account of an installation. Empty if Hephaestus did not record it, or erased it. */
    @Transactional(readOnly = true)
    public Optional<Long> findAccountId(long installationId) {
        return requests.findAccountId(installationId);
    }

    /** An uninstalled installation that got no workspace leaves nothing to decide. */
    @Transactional
    public void forgetUnadopted(long installationId) {
        requests.deleteUnadopted(installationId);
    }
}
