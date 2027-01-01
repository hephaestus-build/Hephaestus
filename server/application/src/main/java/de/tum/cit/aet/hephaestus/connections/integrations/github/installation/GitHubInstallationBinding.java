package de.tum.cit.aet.hephaestus.connections.integrations.github.installation;

import de.tum.cit.aet.hephaestus.accounts.identity.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.PersonDataCopyFence;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionProblemRecorder;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionProblemType;
import de.tum.cit.aet.hephaestus.connections.connection.InstalledAccounts;
import de.tum.cit.aet.hephaestus.connections.connection.ProviderUninstalls;
import de.tum.cit.aet.hephaestus.connections.connection.StoredConnectionQuery;
import de.tum.cit.aet.hephaestus.connections.contract.InstalledAccount;
import de.tum.cit.aet.hephaestus.connections.integrations.ConnectFailure;
import de.tum.cit.aet.hephaestus.connections.integrations.ConnectRefusedException;
import de.tum.cit.aet.hephaestus.connections.integrations.ConnectionConfig;
import de.tum.cit.aet.hephaestus.connections.integrations.github.connection.GitHubAppConfig;
import de.tum.cit.aet.hephaestus.connections.integrations.github.connection.GitHubPatConfig;
import de.tum.cit.aet.hephaestus.connections.integrations.github.credential.GitHubAppTokenService;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.workspaces.AccountType;
import de.tum.cit.aet.hephaestus.workspaces.Workspace.WorkspaceStatus;
import de.tum.cit.aet.hephaestus.workspaces.spi.AccountWorkspaces;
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
    private final AccountWorkspaces accountWorkspaces;
    private final StoredConnectionQuery connections;
    private final ProviderUninstalls uninstalls;
    private final ConnectionProblemRecorder recorder;
    private final InstalledAccounts installedAccounts;

    void pending(long id, @Nullable Long accountId, @Nullable String login, GitHubAccountType type) {
        gitHubInstallations.pending(id, accountId, login, type);
    }

    /** What a report led to. An installation that the organization filter excludes is not looked at further. */
    public record Reported(boolean filtered, @Nullable Long workspaceId) {
        private static final Reported UNBOUND = new Reported(false, null);
    }

    /** GitHub reported the installation, or listed it at the start of the server. */
    @Transactional
    public Reported report(InstallationData installation) {
        if (installation.accountLogin() == null) {
            log.debug(
                    "Skipped installation: reason=missingAccountLogin, installationId={}",
                    installation.installationId());
            return Reported.UNBOUND;
        }
        return recordIfFiltered(installation) ? new Reported(true, null) : bind(installation, null);
    }

    /** GitHub reported an installation that it suspends. It binds no workspace, because a bound one starts to sync. */
    @Transactional
    public void reportSuspended(InstallationData installation) {
        recordIfFiltered(installation);
    }

    private boolean recordIfFiltered(InstallationData installation) {
        String login = installation.accountLogin();
        if (login == null || accountWorkspaces.allows(login)) return false;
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
     * The caller holds the copy fence. The installation and workspace are locked before choosing the connection.
     *
     * @throws ConnectRefusedException if a previous binding cannot be verified
     */
    @Transactional(propagation = Propagation.MANDATORY)
    public <T> T connect(VerifiedInstallation verified, long workspaceId, Supplier<T> connection) {
        InstallationData installation = verified.data();
        long installationId = installation.installationId();
        Long accountId = installation.accountId();
        GitHubAccountType accountType = installation.accountType();
        boolean recordable = gitHubInstallations.hold(installationId, accountId, accountType);
        // Held before the comparison, so that of two people with two accounts the second sees the account of the first.
        workspaces.findStateForUpdate(workspaceId);
        requireSameAccount(workspaceId, installation);
        T stored = installedAccounts.connectByPerson(installationOf(installation), workspaceId, connection);
        recordAccount(installation, recordable, workspaceId);
        return stored;
    }

    /** Only the provider's immutable account ID can confirm a previous binding. */
    private void requireSameAccount(long workspaceId, InstallationData installation) {
        var earlier = connections.findAll(workspaceId, IntegrationKind.GITHUB);
        if (earlier.isEmpty()) return;
        var id = installation.accountId();
        if (id != null) {
            var existing = earlier.stream()
                    .filter(row -> Long.toString(installation.installationId())
                            .equals(row.config().providerAccountId()))
                    .toList();
            if (existing.size() == 1
                    && accountId(existing.getFirst().config()).map(id::equals).orElse(true)) return;
            if (existing.isEmpty()) {
                // A new installation can coexist with a verified active source. Reconnecting an ended
                // account still needs proof of that account, even if the login has since been reused.
                if (earlier.stream()
                        .anyMatch(row -> row.active() && accountId(row.config()).isPresent())) return;
                if (earlier.stream()
                        .anyMatch(row ->
                                accountId(row.config()).filter(id::equals).isPresent())) return;
            }
        }
        String expected = accounts.providerAccount(workspaceId).orElseThrow().accountLogin();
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
    public Optional<Long> adopt(InstallationData installation, long adminAccountId) {
        return Optional.ofNullable(bind(installation, adminAccountId).workspaceId());
    }

    /**
     * GitHub reported that the App was uninstalled. The installation is held first: an adoption or a person's
     * connection that is in progress commits before this looks for the workspace, and an adoption that has not started
     * finds no record afterwards. Only the installation that the workspace uses ends a connection. An admin can have
     * disconnected it before, or a newer installation replaced it.
     *
     * <p>When its last source ends, the workspace closes in the same transaction.
     * It keeps all its data, and an owner can still delete it.
     */
    @Transactional
    public void end(long installationId) {
        gitHubInstallations.hold(installationId);
        Optional<Long> ended = lockKnownWorkspace(installationId)
                .map(WorkspaceState::id)
                .filter(workspaceId -> uninstalls.record(
                        workspaceId,
                        IntegrationKind.GITHUB,
                        Long.toString(installationId),
                        "PROVIDER_UNINSTALLED",
                        "provider-uninstall-github-" + installationId,
                        "GitHub reported the installation was deleted"));
        ended.filter(workspaceId -> !connections.hasActiveSource(workspaceId)).ifPresent(workspaceId -> {
            accountWorkspaces.close(workspaceId);
            log.info(
                    "Closed workspace after vendor-side uninstall: workspaceId={}, installationId={}",
                    workspaceId,
                    installationId);
        });
        gitHubInstallations.forgetUnadopted(installationId);
        log.info(
                "Completed installation cleanup: installationId={}, connectionEnded={}",
                installationId,
                ended.isPresent());
    }

    /**
     * GitHub reported whether it suspends the installation. An installation without an active connection changes
     * nothing. The workspace is locked first, as every change of a connection does.
     */
    @Transactional
    public void reportSuspension(long installationId, boolean suspended) {
        appTokens.forget(installationId);
        lockKnownWorkspace(installationId)
                .ifPresent(workspace -> connections.active(workspace.id(), IntegrationKind.GITHUB).stream()
                        .filter(connection -> Long.toString(installationId)
                                .equals(connection.config().providerAccountId()))
                        .forEach(connection -> recorder.report(
                                connection.id(),
                                workspace.id(),
                                ConnectionProblemType.PROVIDER_SUSPENDED,
                                !suspended)));
    }

    /** GitHub reported the account of the installation. Work stores its organization, also without a workspace. */
    @Transactional(propagation = Propagation.MANDATORY)
    public void reportAccount(InstallationData installation) {
        installedAccounts.update(installationOf(installation));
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
    public Outlook foresee(@Nullable Long accountId, @Nullable String accountLogin, GitHubAccountType accountType) {
        boolean joins = false;
        boolean usesToken = false;
        if (accountId != null && accountType == GitHubAccountType.ORGANIZATION) {
            var holder = installedAccounts
                    .findHolder(accountOf(accountId, accountLogin, accountType, null, null), IntegrationKind.GITHUB)
                    .orElse(null);
            if (holder != null
                    && (holder.workspace().purged() || holder.workspace().beingDeleted())) {
                return new Outlook(GitHubInstallationWait.DELETION, false);
            }
            joins = holder != null;
            usesToken = holder != null && holder.usesToken();
        } else if (accountId != null) {
            joins = gitHubInstallations.joinsWorkspaceOfPerson(accountId);
        }
        // A report about an account that the filter excludes binds nothing, so only an adoption does.
        boolean filtered = accountLogin != null && !accountWorkspaces.allows(accountLogin);
        boolean approval = filtered || (gitHubInstallations.requiresApproval() && (!joins || usesToken));
        return new Outlook(approval ? GitHubInstallationWait.APPROVAL : GitHubInstallationWait.CONNECTION, joins);
    }

    private Reported bind(InstallationData installation, @Nullable Long adminAccountId) {
        long installationId = installation.installationId();
        // An erasure takes the copy fence and then the person's identity. The connection below takes the copy fence,
        // and a personal account's owner takes their identity, so take the copy fence before either (#6190).
        copies.holdForCapture();
        Long accountId = installation.accountId();
        GitHubAccountType accountType = installation.accountType();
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
        // A declined installation joins a workspace only when an instance admin adopts it after all.
        boolean decided = adminAccountId == null && gitHubInstallations.isDecided(installationId);
        if (workspaceId == null && accountType == GitHubAccountType.USER && recordable && !decided) {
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
        var newWorkspace = adminAccountId != null ? NewWorkspace.ALLOWED : newWorkspace(installation, decided);
        var result = installedAccounts.connect(
                installationOf(installation), workspaceId, newWorkspace == NewWorkspace.ALLOWED, adminAccountId);
        return switch (result.outcome()) {
            case CONNECTED -> {
                long bound = Objects.requireNonNull(result.workspaceId());
                recordAccount(installation, recordable, bound);
                yield new Reported(false, bound);
            }
            case KEEPS_TOKEN -> {
                log.info(
                        "Skipped installation: reason=workspaceUsesToken, workspaceId={}, installationId={}",
                        result.workspaceId(),
                        installationId);
                yield new Reported(false, result.workspaceId());
            }
            case PURGED -> {
                log.info(
                        "Skipped installation: reason=purgedOrganizationWorkspace, workspaceId={}, installationId={}",
                        result.workspaceId(),
                        installationId);
                yield Reported.UNBOUND;
            }
            case BEING_DELETED -> {
                // The deletion ends each connection of the workspace and uninstalls its installation. The erasure of
                // the connection or the purge frees the organization, and GitHubPendingInstallationJob then decides.
                recordWaiting(installation);
                yield Reported.UNBOUND;
            }
            case NOT_ALLOWED -> {
                withoutWorkspace(installation, newWorkspace);
                yield Reported.UNBOUND;
            }
        };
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

    /** Whether an account without a workspace gets a new one from a report of GitHub. */
    private enum NewWorkspace {
        ALLOWED,
        /** The installation had its one workspace, which is gone now, or an instance admin declined it. */
        DECIDED,
        /** An instance admin or a person decides first. */
        WAITS,
        /** GitHub did not say whose account it is. */
        NO_ACCOUNT
    }

    /** It records nothing, because the account can have a workspace, which then takes the installation. */
    private NewWorkspace newWorkspace(InstallationData installation, boolean decided) {
        if (decided) return NewWorkspace.DECIDED;
        // While someone connects a workspace to GitHub, the installation can be theirs.
        if (gitHubInstallations.requiresApproval()
                || gitHubInstallations.isSomeoneConnecting()
                || gitHubInstallations.belongsToDisconnectedWorkspace(
                        installation.accountId(), installation.accountType())) {
            return NewWorkspace.WAITS;
        }
        return installation.accountId() == null ? NewWorkspace.NO_ACCOUNT : NewWorkspace.ALLOWED;
    }

    private void withoutWorkspace(InstallationData installation, NewWorkspace reason) {
        long installationId = installation.installationId();
        switch (reason) {
            case DECIDED -> log.info("Skipped installation: reason=alreadyDecided, installationId={}", installationId);
            case WAITS -> recordWaiting(installation);
            case NO_ACCOUNT ->
                log.warn("Skipped installation: reason=accountNotStored, installationId={}", installationId);
            case ALLOWED -> throw new IllegalStateException("An allowed workspace was not created");
        }
    }

    private InstalledAccounts.Installation installationOf(InstallationData installation) {
        var config = new GitHubAppConfig(installation.installationId(), appTokens.appId(), null);
        String login = installation.accountLogin();
        String management = login == null || installation.accountId() == null
                ? null
                : config.managementUrl(
                        installation.accountType() == GitHubAccountType.ORGANIZATION
                                ? AccountType.ORG
                                : AccountType.USER,
                        login,
                        installation.managementUrl());
        return new InstalledAccounts.Installation(
                installation.installationId(),
                config,
                accountOf(
                        installation.accountId(),
                        installation.accountLogin(),
                        installation.accountType(),
                        installation.avatarUrl(),
                        management),
                installation.repositories());
    }

    private InstalledAccount accountOf(
            @Nullable Long id,
            @Nullable String login,
            GitHubAccountType type,
            @Nullable String avatarUrl,
            @Nullable String managementUrl) {
        return new InstalledAccount(
                gitHubInstallations.gitHubProviderId(),
                id,
                login,
                switch (type) {
                    case ORGANIZATION -> InstalledAccount.Type.ORGANIZATION;
                    case USER -> InstalledAccount.Type.USER;
                },
                avatarUrl,
                managementUrl);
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
