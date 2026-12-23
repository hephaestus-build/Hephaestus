package de.tum.cit.aet.hephaestus.connections.provider.github.installation;

import de.tum.cit.aet.hephaestus.accounts.identity.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.PersonDataCopyFence;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionProblemRecorder;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionProblemType;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionQueries;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionState;
import de.tum.cit.aet.hephaestus.connections.connection.InstallationConnections;
import de.tum.cit.aet.hephaestus.connections.connection.ProviderUninstalls;
import de.tum.cit.aet.hephaestus.connections.provider.github.InstallationListener;
import de.tum.cit.aet.hephaestus.connections.provider.github.InstallationListener.AccountType;
import de.tum.cit.aet.hephaestus.connections.provider.github.InstallationListener.InstallationData;
import de.tum.cit.aet.hephaestus.connections.provider.github.credential.GitHubAppTokenService;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.workspaces.RepositorySelection;
import de.tum.cit.aet.hephaestus.workspaces.Workspace.WorkspaceStatus;
import de.tum.cit.aet.hephaestus.workspaces.WorkspaceScopeFilter;
import de.tum.cit.aet.hephaestus.workspaces.spi.WorkspaceSummaryQuery;
import de.tum.cit.aet.hephaestus.workspaces.spi.WorkspaceSummaryQuery.WorkspaceState;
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
    private final InstallationConnections installations;
    private final WorkspaceSummaryQuery workspaces;
    private final InstallationConnector connector;
    private final WorkspaceScopeFilter scopeFilter;
    private final ConnectionQueries connections;
    private final ProviderUninstalls uninstalls;
    private final ConnectionProblemRecorder recorder;
    private final InstallationListener work;

    /**
     * What a report led to. An installation that the organization filter excludes is not looked at further.
     *
     * @param activated whether the report activated the connection, which starts the first sync after the commit
     */
    public record Reported(boolean filtered, @Nullable Long workspaceId, boolean activated) {
        private static final Reported UNBOUND = new Reported(false, null, false);
    }

    /**
     * GitHub reported the installation, by a webhook or at server start.
     *
     * @param selection null keeps the workspace's selection
     */
    @Transactional
    public Reported report(InstallationData installation, @Nullable RepositorySelection selection) {
        long installationId = installation.installationId();
        String login = installation.accountLogin();
        if (login == null) {
            log.debug("Skipped installation: reason=missingAccountLogin, installationId={}", installationId);
            return Reported.UNBOUND;
        }
        if (!scopeFilter.isOrganizationAllowed(login)) {
            log.debug("Skipped installation: reason=organizationFiltered, installationId={}", installationId);
            gitHubInstallations.recordFiltered(
                    installationId, installation.accountId(), login, installation.accountType());
            return new Reported(true, null, false);
        }
        return bind(installation, selection, null);
    }

    /** GitHub listed the installation for the configured App, so a connection without an App ID gets the one of this App. */
    public void recordApp(long installationId) {
        installations
                .findWorkspaceId(installationId)
                .ifPresent(workspaceId -> connector.recordApp(workspaceId, installationId, appTokens.appId()));
    }

    /**
     * A person connects the workspace to the installation. The organization filter does not apply to their decision.
     * The workspace takes the account and its organization before {@code connection} stores the connection row, and the
     * binding is recorded after it. The caller holds the copy fence and no workspace.
     */
    @Transactional(propagation = Propagation.MANDATORY)
    public <T> T connect(VerifiedInstallation verified, long workspaceId, Supplier<T> connection) {
        InstallationData installation = verified.data();
        long installationId = installation.installationId();
        Long accountId = installation.accountId();
        AccountType accountType = installation.accountType();
        boolean recordable = gitHubInstallations.hold(installationId, accountId, accountType);
        work.provision(installation, verified.repositorySelection(), workspaceId, null);
        T stored = connection.get();
        if (recordable) gitHubInstallations.recordBound(installationId, accountId, accountType, workspaceId);
        return stored;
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
        lockKnownWorkspace(installationId)
                .ifPresent(workspace -> connections
                        .findByProviderAccountId(workspace.id(), IntegrationKind.GITHUB, Long.toString(installationId))
                        .filter(connection -> connection.state() == ConnectionState.ACTIVE)
                        .ifPresent(connection -> recorder.report(
                                connection.id(),
                                workspace.id(),
                                ConnectionProblemType.PROVIDER_SUSPENDED,
                                !suspended)));
    }

    /**
     * Requests the sync of a workspace that the provider resumed. A connection that becomes active starts its first
     * sync without this.
     */
    @Transactional(propagation = Propagation.MANDATORY)
    public void requestSync(long installationId) {
        installations
                .findWorkspaceId(installationId)
                .flatMap(workspaces::findState)
                .filter(WorkspaceState::active)
                .filter(workspace -> !gitHubInstallations.awaitsPerson(workspace.id(), installationId))
                .ifPresent(workspace -> work.onInstallationSyncRequested(workspace.id()));
    }

    private Reported bind(
            InstallationData installation, @Nullable RepositorySelection selection, @Nullable Long adminAccountId) {
        long installationId = installation.installationId();
        // A replayed event must not start a suspended installation again.
        if (appTokens.isInstallationMarkedSuspended(installationId)) {
            log.info("Skipped installation: reason=installationSuspended, installationId={}", installationId);
            return Reported.UNBOUND;
        }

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
            if (recordable) gitHubInstallations.recordBound(installationId, accountId, accountType, known.id());
            log.info("Skipped installation: reason=awaitsPerson, installationId={}", installationId);
            return Reported.UNBOUND;
        }

        Long workspaceId = known == null ? null : known.id();
        // A login is not unique and a personal account's workspace cannot prove its owner, so only an
        // organization's immutable id finds the workspace that the installation joins.
        if (workspaceId == null && accountType == AccountType.ORGANIZATION && accountId != null) {
            var ofOrganization = work.lockForOrganization(accountId).orElse(null);
            if (ofOrganization != null && ofOrganization.purged()) {
                log.info(
                        "Skipped installation: reason=purgedOrganizationWorkspace, workspaceId={}, installationId={}",
                        ofOrganization.id(),
                        installationId);
                return Reported.UNBOUND;
            }
            if (ofOrganization != null && connector.usesToken(ofOrganization.id())) {
                log.info(
                        "Skipped installation: reason=workspaceUsesToken, workspaceId={}, installationId={}",
                        ofOrganization.id(),
                        installationId);
                return new Reported(false, ofOrganization.id(), false);
            }
            workspaceId = ofOrganization == null ? null : ofOrganization.id();
        }
        if (workspaceId == null && adminAccountId == null && !getsWorkspace(installation)) return Reported.UNBOUND;

        Long bound = work.provision(installation, selection, workspaceId, adminAccountId)
                .orElse(null);
        if (bound == null) {
            log.warn("Skipped installation: reason=accountNotStored, installationId={}", installationId);
            return Reported.UNBOUND;
        }
        boolean activated = connector.toInstallation(
                bound,
                appTokens.appId(),
                installationId,
                installation.accountLogin(),
                "install-bind-" + installationId);
        if (recordable) gitHubInstallations.recordBound(installationId, accountId, accountType, bound);
        // The repositories need the active connection.
        if (!installation.repositories().isEmpty())
            work.onRepositoriesAdded(installationId, installation.repositories());
        return new Reported(false, bound, activated);
    }

    private Optional<WorkspaceState> lockKnownWorkspace(long installationId) {
        return installations.findWorkspaceId(installationId).flatMap(workspaces::findStateForUpdate);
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
        if (gitHubInstallations.awaitsDecision()
                || gitHubInstallations.belongsToDisconnectedWorkspace(
                        installation.accountId(), installation.accountType())) {
            gitHubInstallations.recordPending(
                    installationId, installation.accountId(), login, installation.accountType());
            log.info("Installation waits for a decision: installationId={}", installationId);
            return false;
        }
        return true;
    }
}
