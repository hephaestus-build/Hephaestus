package de.tum.cit.aet.hephaestus.connections.provider.github.installation;

import de.tum.cit.aet.hephaestus.accounts.identity.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.PersonDataCopyFence;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionProblemRecorder;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionProblemType;
import de.tum.cit.aet.hephaestus.connections.connection.ProviderUninstalls;
import de.tum.cit.aet.hephaestus.connections.connection.StoredConnectionQuery;
import de.tum.cit.aet.hephaestus.connections.provider.ConnectFailure;
import de.tum.cit.aet.hephaestus.connections.provider.ConnectRefusedException;
import de.tum.cit.aet.hephaestus.connections.provider.ConnectionConfig;
import de.tum.cit.aet.hephaestus.connections.provider.github.WorkspaceSetup;
import de.tum.cit.aet.hephaestus.connections.provider.github.WorkspaceSetup.AccountType;
import de.tum.cit.aet.hephaestus.connections.provider.github.WorkspaceSetup.InstallationData;
import de.tum.cit.aet.hephaestus.connections.provider.github.connection.GitHubAppConfig;
import de.tum.cit.aet.hephaestus.connections.provider.github.connection.GitHubPatConfig;
import de.tum.cit.aet.hephaestus.connections.provider.github.credential.GitHubAppTokenService;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.workspaces.RepositorySelection;
import de.tum.cit.aet.hephaestus.workspaces.Workspace.WorkspaceStatus;
import de.tum.cit.aet.hephaestus.workspaces.WorkspaceScopeFilter;
import de.tum.cit.aet.hephaestus.workspaces.spi.WorkspaceProviderAccounts;
import de.tum.cit.aet.hephaestus.workspaces.spi.WorkspaceSummaryQuery;
import de.tum.cit.aet.hephaestus.workspaces.spi.WorkspaceSummaryQuery.WorkspaceState;
import java.util.Objects;
import java.util.Optional;
import java.util.function.Supplier;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/**
 * Decides which workspace a GitHub App installation is bound to, and binds it. A webhook, the server start, an instance
 * admin's adoption and a person's connection all come here. Each one holds the copy fence, the person of a personal
 * account, the installation and then the workspace, so two of them for one installation see each other's result.
 *
 * <p>It also reports to Connection what GitHub says about a bound installation. Connection decides what that means for
 * the connection.
 */
@Component
@ConditionalOnServerRole
@RequiredArgsConstructor
public class GitHubInstallationBinding {

    private static final Logger log = LoggerFactory.getLogger(GitHubInstallationBinding.class);

    private final GitHubAppTokenService appTokens;
    private final PersonDataCopyFence copies;
    private final GitHubInstallations gitHubInstallations;
    private final WorkspaceSummaryQuery workspaces;
    private final WorkspaceProviderAccounts accounts;
    private final InstallationConnector connector;
    private final WorkspaceScopeFilter scopeFilter;
    private final StoredConnectionQuery connections;
    private final ProviderUninstalls uninstalls;
    private final ConnectionProblemRecorder recorder;
    private final WorkspaceSetup work;

    /** What a report led to. An installation that the organization filter excludes is not looked at further. */
    public record Reported(boolean filtered, @Nullable Long workspaceId) {
        private static final Reported UNBOUND = new Reported(false, null);
    }

    /**
     * GitHub reported the installation, by a webhook or at server start.
     *
     * @param selection null keeps the workspace's selection
     */
    @Transactional
    public Reported report(InstallationData installation, @Nullable RepositorySelection selection) {
        if (installation.accountLogin() == null) {
            log.debug(
                    "Skipped installation: reason=missingAccountLogin, installationId={}",
                    installation.installationId());
            return Reported.UNBOUND;
        }
        return recordIfFiltered(installation) ? new Reported(true, null) : bind(installation, selection, null);
    }

    /** GitHub reported an installation that it suspends. It binds no workspace, because a bound one starts to sync. */
    @Transactional
    public void reportSuspended(InstallationData installation) {
        recordIfFiltered(installation);
    }

    private boolean recordIfFiltered(InstallationData installation) {
        String login = installation.accountLogin();
        if (login == null || scopeFilter.isOrganizationAllowed(login)) return false;
        long installationId = installation.installationId();
        log.debug("Skipped installation: reason=organizationFiltered, installationId={}", installationId);
        gitHubInstallations.recordFiltered(installationId, installation.accountId(), login, installation.accountType());
        return true;
    }

    /** GitHub listed the installation for the configured App, so a connection without an App ID gets the one of this App. */
    public void recordApp(long installationId) {
        findWorkspaceId(installationId)
                .ifPresent(workspaceId -> connector.recordApp(workspaceId, installationId, appTokens.appId()));
    }

    /**
     * A person connects the workspace to the installation. The organization filter does not apply to their decision.
     * The workspace takes the account and its organization before {@code connection} stores the connection row, and the
     * binding is recorded after it. The caller holds the copy fence and no workspace.
     *
     * @throws ConnectRefusedException if the workspace was connected to another account before
     */
    @Transactional(propagation = Propagation.MANDATORY)
    public <T> T connect(VerifiedInstallation verified, long workspaceId, Supplier<T> connection) {
        InstallationData installation = verified.data();
        long installationId = installation.installationId();
        Long accountId = installation.accountId();
        AccountType accountType = installation.accountType();
        boolean recordable = gitHubInstallations.hold(installationId, accountId, accountType);
        // Held before the comparison, so that of two people with two accounts the second sees the account of the first.
        workspaces.findStateForUpdate(workspaceId);
        requireSameAccount(workspaceId, installation);
        work.provision(installation, verified.repositorySelection(), workspaceId, null);
        T stored = connection.get();
        recordAccount(installation, recordable, workspaceId);
        return stored;
    }

    /**
     * A disconnected workspace keeps its members, practices and settings, so it takes no other account. GitHub's ID
     * decides, because the login can change. If no connection stored an ID, only the login is left, so an account that
     * was renamed since is refused.
     */
    private void requireSameAccount(long workspaceId, InstallationData installation) {
        var earlier = connections.findAll(workspaceId, IntegrationKind.GITHUB);
        if (earlier.isEmpty()) return;
        String expected = accounts.providerAccount(workspaceId).orElseThrow().accountLogin();
        boolean same = earlier.stream()
                .flatMap(connection -> accountId(connection.config()).stream())
                .findFirst()
                .map(stored -> stored.equals(installation.accountId()))
                .orElseGet(() -> expected.equalsIgnoreCase(installation.accountLogin()));
        if (same) return;
        throw new ConnectRefusedException(
                ConnectFailure.OTHER_ACCOUNT,
                "This workspace was connected to the GitHub account " + expected + " before. The app is installed on "
                        + installation.accountLogin()
                        + ", and Hephaestus cannot confirm that this is the same account. Install the app on the"
                        + " account from before.");
    }

    private Optional<Long> accountId(ConnectionConfig config) {
        return switch (config) {
            case GitHubPatConfig token -> Optional.ofNullable(token.accountId());
            case GitHubAppConfig installed ->
                Optional.ofNullable(installed.installationId()).flatMap(gitHubInstallations::findAccountId);
            default -> Optional.empty();
        };
    }

    /**
     * An instance admin adopts the installation: it joins the workspace that it already has, or gets one with the admin
     * as its owner. The organization filter does not apply to the admin's decision.
     *
     * @return the workspace, or empty if the installation cannot have one
     */
    @Transactional(propagation = Propagation.MANDATORY)
    public Optional<Long> adopt(InstallationData installation, RepositorySelection selection, long adminAccountId) {
        return Optional.ofNullable(bind(installation, selection, adminAccountId).workspaceId());
    }

    /**
     * GitHub reported that the App was uninstalled. The installation is held first: an adoption or a person's
     * connection that is in progress commits before this looks for the workspace, and an adoption that has not started
     * finds no record afterwards. Only the installation that the workspace uses ends a connection. An admin can have
     * disconnected it before, or a newer installation replaced it.
     */
    @Transactional
    public void end(long installationId) {
        gitHubInstallations.hold(installationId);
        boolean ended = lockKnownWorkspace(installationId)
                .filter(workspace -> uninstalls.record(
                        workspace.id(),
                        IntegrationKind.GITHUB,
                        Long.toString(installationId),
                        "PROVIDER_UNINSTALLED",
                        "provider-uninstall-github-" + installationId,
                        "GitHub reported the installation was deleted"))
                .isPresent();
        gitHubInstallations.forgetUnadopted(installationId);
        log.info("Completed installation cleanup: installationId={}, connectionEnded={}", installationId, ended);
    }

    /**
     * GitHub reported whether it suspends the installation. An installation without an active connection changes
     * nothing. The workspace is locked first, as every change of a connection does, because it follows the report.
     */
    @Transactional
    public void reportSuspension(long installationId, boolean suspended) {
        appTokens.forget(installationId);
        lockKnownWorkspace(installationId)
                .ifPresent(workspace -> connections
                        .findActive(workspace.id(), IntegrationKind.GITHUB)
                        .filter(connection -> Long.toString(installationId)
                                .equals(connection.config().providerAccountId()))
                        .ifPresent(connection -> recorder.report(
                                connection.id(),
                                workspace.id(),
                                ConnectionProblemType.PROVIDER_SUSPENDED,
                                !suspended)));
    }

    /**
     * What an installation without a workspace waits for.
     *
     * @param joinsWorkspace whether it gets no new workspace, because it belongs to the one that its account already
     *     has. A workspace that reads GitHub with a token keeps the token and does not use the installation.
     */
    public record Outlook(GitHubInstallationWait waitsFor, boolean joinsWorkspace) {}

    /**
     * Foresees what {@link #report} and {@link #adopt} do with an installation that has no workspace, for the people who
     * read about it. It locks and changes nothing, so the answer can be old when one of them runs. An
     * organization's workspace that reads GitHub with a token is the exception: a report leaves it unchanged, also when
     * this answers {@code CONNECTION}.
     */
    @Transactional(propagation = Propagation.MANDATORY)
    public Outlook foresee(@Nullable Long accountId, @Nullable String accountLogin, AccountType accountType) {
        boolean joins = false;
        boolean usesToken = false;
        if (accountId != null && accountType == AccountType.ORGANIZATION) {
            var ofOrganization = work.findForOrganization(accountId).orElse(null);
            if (ofOrganization != null && (ofOrganization.purged() || ofOrganization.beingDeleted())) {
                return new Outlook(GitHubInstallationWait.DELETION, false);
            }
            joins = ofOrganization != null;
            usesToken = ofOrganization != null && connector.usesToken(ofOrganization.id());
        } else if (accountId != null) {
            joins = gitHubInstallations.joinsWorkspaceOfPerson(accountId);
        }
        // A report about an account that the filter excludes binds nothing, so only an adoption does.
        boolean filtered = accountLogin != null && !scopeFilter.isOrganizationAllowed(accountLogin);
        boolean approval = filtered || (gitHubInstallations.requiresApproval() && (!joins || usesToken));
        return new Outlook(approval ? GitHubInstallationWait.APPROVAL : GitHubInstallationWait.CONNECTION, joins);
    }

    private Reported bind(
            InstallationData installation, @Nullable RepositorySelection selection, @Nullable Long adminAccountId) {
        long installationId = installation.installationId();
        // An erasure takes the copy fence and then the person's identity. The connection below takes the copy fence,
        // and a personal account's owner takes their identity, so take the copy fence before either (#6190).
        copies.holdForCapture();
        Long accountId = installation.accountId();
        AccountType accountType = installation.accountType();
        boolean recordable = gitHubInstallations.hold(installationId, accountId, accountType);

        WorkspaceState known = lockKnownWorkspace(installationId).orElse(null);
        if (known != null && WorkspaceStatus.PURGED.name().equals(known.status())) {
            log.info("Skipped installation: reason=purgedWorkspace, installationId={}", installationId);
            return Reported.UNBOUND;
        }
        if (known != null && gitHubInstallations.awaitsPerson(known.id(), installationId)) {
            // A connection that ended before Hephaestus recorded bound installations gets its record here.
            recordAccount(installation, recordable, known.id());
            log.info("Skipped installation: reason=awaitsPerson, installationId={}", installationId);
            return Reported.UNBOUND;
        }

        Long workspaceId = known == null ? null : known.id();
        // A login is not unique, so only the immutable id of the account finds the workspace that the installation
        // joins.
        if (workspaceId == null && accountType == AccountType.ORGANIZATION && accountId != null) {
            var ofOrganization = work.lockForOrganization(accountId).orElse(null);
            if (ofOrganization != null && ofOrganization.purged()) {
                log.info(
                        "Skipped installation: reason=purgedOrganizationWorkspace, workspaceId={}, installationId={}",
                        ofOrganization.id(),
                        installationId);
                return Reported.UNBOUND;
            }
            if (ofOrganization != null && ofOrganization.beingDeleted()) {
                // The deletion ends each connection of the workspace and uninstalls its installation. The erasure of
                // the connection or the purge frees the organization, and GitHubPendingInstallationJob then decides.
                recordWaiting(installation);
                return Reported.UNBOUND;
            }
            if (ofOrganization != null && connector.usesToken(ofOrganization.id())) {
                log.info(
                        "Skipped installation: reason=workspaceUsesToken, workspaceId={}, installationId={}",
                        ofOrganization.id(),
                        installationId);
                return new Reported(false, ofOrganization.id());
            }
            workspaceId = ofOrganization == null ? null : ofOrganization.id();
        }
        // A declined installation joins a workspace only when an instance admin adopts it after all.
        boolean decided = adminAccountId == null && gitHubInstallations.isDecided(installationId);
        if (workspaceId == null && accountType == AccountType.USER && recordable && !decided) {
            workspaceId = gitHubInstallations
                    .lockWorkspaceOfPerson(Objects.requireNonNull(accountId))
                    .orElse(null);
            if (workspaceId != null) {
                // The person can be connecting the account to another workspace, which would refuse it after this.
                if (adminAccountId == null && gitHubInstallations.isSomeoneConnecting()) {
                    recordWaiting(installation);
                    return Reported.UNBOUND;
                }
                gitHubInstallations.reopen(workspaceId);
            }
        }
        if (workspaceId == null && adminAccountId == null && !getsWorkspace(installation)) return Reported.UNBOUND;

        Long bound = work.provision(installation, selection, workspaceId, adminAccountId)
                .orElse(null);
        if (bound == null) {
            log.warn("Skipped installation: reason=accountNotStored, installationId={}", installationId);
            return Reported.UNBOUND;
        }
        connector.toInstallation(
                bound,
                appTokens.appId(),
                installationId,
                installation.accountLogin(),
                "install-bind-" + installationId);
        recordAccount(installation, recordable, bound);
        // The repositories need the active connection.
        if (!installation.repositories().isEmpty()) work.addRepositories(installationId, installation.repositories());
        return new Reported(false, bound);
    }

    /**
     * Records which account the workspace is bound to. An erased person's account is not recorded. Their login names
     * the workspace while it exists, and its purge erases it. An account that is reported without an ID can be anyone's.
     */
    private void recordAccount(InstallationData installation, boolean recordable, long workspaceId) {
        Long accountId = installation.accountId();
        if (recordable) {
            gitHubInstallations.recordBound(
                    installation.installationId(), accountId, installation.accountType(), workspaceId);
        } else if (accountId != null) {
            connector.leaveLoginToPurge(workspaceId);
        }
    }

    private Optional<WorkspaceState> lockKnownWorkspace(long installationId) {
        return findWorkspaceId(installationId).flatMap(workspaces::findStateForUpdate);
    }

    private Optional<Long> findWorkspaceId(long installationId) {
        return connections.findInstallationWorkspaceId(installationId);
    }

    /** Whether an installation without a workspace gets one now. One that waits is recorded. */
    private boolean getsWorkspace(InstallationData installation) {
        long installationId = installation.installationId();
        String login = installation.accountLogin();
        if (login == null || login.isBlank()) {
            throw new IllegalArgumentException(
                    "Cannot create workspace from installation " + installationId + " without accountLogin.");
        }
        if (gitHubInstallations.isDecided(installationId)) {
            // The installation had its one workspace, which is gone now, or an instance admin declined it.
            log.info("Skipped installation: reason=alreadyDecided, installationId={}", installationId);
            return false;
        }
        // While someone connects a workspace to GitHub, the installation can be theirs.
        if (gitHubInstallations.requiresApproval()
                || gitHubInstallations.isSomeoneConnecting()
                || gitHubInstallations.belongsToDisconnectedWorkspace(
                        installation.accountId(), installation.accountType())) {
            recordWaiting(installation);
            return false;
        }
        return true;
    }

    private void recordWaiting(InstallationData installation) {
        gitHubInstallations.recordPending(
                installation.installationId(),
                installation.accountId(),
                Objects.requireNonNull(installation.accountLogin()),
                installation.accountType());
        log.info("Installation waits for a decision: installationId={}", installation.installationId());
    }
}
