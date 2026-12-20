package de.tum.cit.aet.hephaestus.integration.scm.gitlab.connect;

import de.tum.cit.aet.hephaestus.connections.integration.core.connection.ConnectionConfig;
import de.tum.cit.aet.hephaestus.connections.integration.core.connection.identity.GitLabWorkspaceInstance;
import de.tum.cit.aet.hephaestus.connections.integration.core.spi.ApiCredentialProvider.BearerToken;
import de.tum.cit.aet.hephaestus.connections.integration.core.spi.ConnectionQueries;
import de.tum.cit.aet.hephaestus.connections.integration.core.spi.ConnectionStrategy;
import de.tum.cit.aet.hephaestus.core.exception.InvalidInputException;
import de.tum.cit.aet.hephaestus.core.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.integration.core.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.integration.core.spi.IntegrationRef;
import de.tum.cit.aet.hephaestus.integration.core.spi.IntegrationState;
import de.tum.cit.aet.hephaestus.integration.scm.gitlab.workspace.GitLabPreflightService;
import de.tum.cit.aet.hephaestus.integration.scm.workspace.ScmWorkspaceContentEraser;
import de.tum.cit.aet.hephaestus.workspaces.spi.WorkspaceProviderAccounts;
import java.util.Map;
import org.springframework.stereotype.Component;

/**
 * GitLab connection lifecycle strategy.
 *
 * <p>A GitLab connection is provisioned when its workspace is created, which checks the instance and the
 * token first. {@link #initiate} reconnects a disconnected workspace to that same group with a freshly
 * verified token; {@link #finalizeConnect} is never reached.
 *
 * <p>The durable resource repair cannot revoke the PAT itself (GitLab PATs are revocable only from the
 * user's profile page — there is no third-party revoke API), but it DOES tear down the group
 * webhook we registered on connect, using the PAT it reads before the disconnect clears it.
 *
 * <p>Disconnect is GitLab's <b>only</b> erase trigger: unlike a GitHub App there is no vendor-side
 * uninstall signal for a PAT.
 */
@ConditionalOnServerRole
@Component
public class GitLabConnectionStrategy implements ConnectionStrategy {

    private final ScmWorkspaceContentEraser contentEraser;
    private final ConnectionQueries connections;
    private final WorkspaceProviderAccounts providerAccounts;
    private final GitLabWorkspaceInstance instance;
    private final GitLabPreflightService preflight;

    public GitLabConnectionStrategy(
            ScmWorkspaceContentEraser contentEraser,
            ConnectionQueries connections,
            WorkspaceProviderAccounts providerAccounts,
            GitLabWorkspaceInstance instance,
            GitLabPreflightService preflight) {
        this.contentEraser = contentEraser;
        this.connections = connections;
        this.providerAccounts = providerAccounts;
        this.instance = instance;
        this.preflight = preflight;
    }

    @Override
    public IntegrationKind kind() {
        return IntegrationKind.GITLAB;
    }

    @Override
    public ConnectInitiation.ReconnectSource initiate(InitiateRequest request) {
        String token = request.userInput().get("personalAccessToken");
        if (token == null || token.isBlank()) {
            throw new InvalidInputException("Enter a personal access token to reconnect GitLab.");
        }
        String serverUrl = instance.require(null);
        var previous = connections
                .findReferenced(new IntegrationRef(IntegrationKind.GITLAB, request.workspaceId(), serverUrl))
                .filter(connection -> connection.state() == IntegrationState.UNINSTALLED)
                .orElseThrow(
                        () -> new InvalidInputException(
                                "This workspace has no disconnected GitLab connection. Create a GitLab workspace to connect one."));
        var config = groupConfig(previous.config());
        var account = providerAccounts
                .providerAccount(request.workspaceId())
                .orElseThrow(() -> new InvalidInputException("This workspace no longer exists."));
        long groupId = preflight.resolveAccountId(token, serverUrl, account.accountLogin());
        if (groupId != config.gitlabGroupId()) {
            throw new InvalidInputException("The GitLab group has changed. Create a workspace for the new group.");
        }
        return new ConnectInitiation.ReconnectSource(
                new BearerToken(token, null), serverUrl, GitLabConnectionStrategy::reconnectConfig);
    }

    /** The new token has no health history and must not take over a group hook pending removal. */
    public static ConnectionConfig.GitLabConfig reconnectConfig(ConnectionConfig current) {
        return groupConfig(current).withTokenMetadata(null).withGitlabWebhookId(null);
    }

    private static ConnectionConfig.GitLabConfig groupConfig(ConnectionConfig current) {
        if (!(current instanceof ConnectionConfig.GitLabConfig gitlab)) {
            throw new IllegalStateException("The disconnected GitLab connection has no group configuration.");
        }
        return gitlab;
    }

    @Override
    public ConnectFinalization finalizeConnect(IntegrationRef ref, Map<String, String> callbackParams) {
        return new ConnectFinalization.Failed(
                "GitLab has no vendor callback. You make a GitLab connection when you create a GitLab workspace.");
    }

    @Override
    public void eraseLocalData(IntegrationRef ref) {
        contentEraser.eraseWorkspaceScmMirror(ref.workspaceId());
    }
}
