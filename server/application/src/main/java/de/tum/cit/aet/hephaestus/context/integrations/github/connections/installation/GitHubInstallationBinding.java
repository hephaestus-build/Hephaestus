package de.tum.cit.aet.hephaestus.context.integrations.github.connections.installation;

import de.tum.cit.aet.hephaestus.accounts.identities.spi.GitProviderRegistry;
import de.tum.cit.aet.hephaestus.accounts.identities.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.context.connections.connection.ConnectionProblemRecorder;
import de.tum.cit.aet.hephaestus.context.connections.connection.ConnectionProblemType;
import de.tum.cit.aet.hephaestus.context.connections.connection.InstalledAccounts;
import de.tum.cit.aet.hephaestus.context.connections.connection.ProviderUninstalls;
import de.tum.cit.aet.hephaestus.context.connections.connection.StoredConnectionQuery;
import de.tum.cit.aet.hephaestus.context.connections.contract.InstalledAccount;
import de.tum.cit.aet.hephaestus.context.connections.integrations.ConnectFailure;
import de.tum.cit.aet.hephaestus.context.connections.integrations.ConnectRefusedException;
import de.tum.cit.aet.hephaestus.context.connections.integrations.WorkspaceConnectionRef;
import de.tum.cit.aet.hephaestus.context.integrations.github.connections.connection.GitHubAppConfig;
import de.tum.cit.aet.hephaestus.context.integrations.github.connections.credential.GitHubAppTokenService;
import de.tum.cit.aet.hephaestus.organizations.workspaces.AccountType;
import de.tum.cit.aet.hephaestus.organizations.workspaces.spi.AccountWorkspaces;
import de.tum.cit.aet.hephaestus.organizations.workspaces.spi.WorkspaceSummaryQuery;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.PersonIdentity;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.PersonSourceNamespace;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.Removals;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import java.util.List;
import java.util.Objects;
import java.util.function.Supplier;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/** A verified administrator connects a workspace. Events can only change that exact connection. */
@Component
@ConditionalOnServerRole
@RequiredArgsConstructor
public class GitHubInstallationBinding {
    private final GitHubAppTokenService appTokens;
    private final Removals removals;
    private final GitProviderRegistry providers;
    private final WorkspaceSummaryQuery workspaces;
    private final AccountWorkspaces accountWorkspaces;
    private final StoredConnectionQuery connections;
    private final ProviderUninstalls uninstalls;
    private final ConnectionProblemRecorder recorder;
    private final InstalledAccounts installedAccounts;

    @Transactional(propagation = Propagation.MANDATORY)
    public <T> T connect(VerifiedInstallation verified, long workspaceId, Supplier<T> connection) {
        var installation = verified.data();
        long serverId = providers
                .findServerId("GITHUB", PersonSourceNamespace.GITHUB_DEFAULT_URL)
                .orElseThrow();
        long accountId = Objects.requireNonNull(installation.accountId());
        if (installation.accountType() == GitHubAccountType.USER
                && !removals.holdForWrite(List.of(new PersonIdentity(serverId, Long.toString(accountId), null)))) {
            throw new ConnectRefusedException(ConnectFailure.NO_ACCESS, "This GitHub account cannot connect.");
        }
        var config = new GitHubAppConfig(installation.installationId(), appTokens.appId(), null);
        var organization = installation.accountType() == GitHubAccountType.ORGANIZATION;
        var login = Objects.requireNonNull(installation.accountLogin());
        var account = new InstalledAccount(
                serverId,
                accountId,
                login,
                organization ? InstalledAccount.Type.ORGANIZATION : InstalledAccount.Type.USER,
                installation.avatarUrl(),
                config.managementUrl(
                        organization ? AccountType.ORG : AccountType.USER, login, installation.managementUrl()));
        return installedAccounts.connectByPerson(
                installation.installationId(), config, account, workspaceId, connection);
    }

    /** Another app may use the same installation number. Recheck under the workspace lock before each change. */
    private boolean current(long workspaceId, long connectionId, long installationId) {
        if (workspaces.findStateForUpdate(workspaceId).isEmpty()) return false;
        return connections
                .findActive(new WorkspaceConnectionRef(IntegrationKind.GITHUB, workspaceId, null, connectionId))
                .filter(row -> row.config() instanceof GitHubAppConfig app
                        && Objects.equals(app.appId(), appTokens.appId())
                        && Objects.equals(app.installationId(), installationId))
                .isPresent();
    }

    @Transactional
    public void end(long workspaceId, long connectionId, long installationId) {
        if (!current(workspaceId, connectionId, installationId)) return;
        appTokens.forget(installationId);
        if (uninstalls.record(
                        workspaceId,
                        IntegrationKind.GITHUB,
                        connectionId,
                        Long.toString(installationId),
                        "PROVIDER_UNINSTALLED",
                        "provider-uninstall-github-" + connectionId,
                        "GitHub reported the installation was deleted")
                && !connections.hasActiveSource(workspaceId)) {
            accountWorkspaces.close(workspaceId);
        }
    }

    @Transactional
    public void reportSuspension(long workspaceId, long connectionId, long installationId, boolean suspended) {
        if (!current(workspaceId, connectionId, installationId)) return;
        appTokens.forget(installationId);
        recorder.report(connectionId, workspaceId, ConnectionProblemType.PROVIDER_SUSPENDED, !suspended);
    }
}
