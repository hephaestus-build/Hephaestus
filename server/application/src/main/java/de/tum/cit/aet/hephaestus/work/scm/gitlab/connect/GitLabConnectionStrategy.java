package de.tum.cit.aet.hephaestus.work.scm.gitlab.connect;

import de.tum.cit.aet.hephaestus.accounts.identity.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.connections.api.ApiCredentialProvider.BearerToken;
import de.tum.cit.aet.hephaestus.connections.api.ConnectionSources;
import de.tum.cit.aet.hephaestus.connections.api.ConnectionTarget;
import de.tum.cit.aet.hephaestus.connections.api.IntegrationRef;
import de.tum.cit.aet.hephaestus.connections.connection.GitLabInstance;
import de.tum.cit.aet.hephaestus.connections.provider.ConnectionStrategy;
import de.tum.cit.aet.hephaestus.platform.errors.InvalidInputException;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.work.scm.gitlab.workspace.GitLabPreflightService;
import de.tum.cit.aet.hephaestus.work.scm.workspace.ScmWorkspaceContentEraser;
import de.tum.cit.aet.hephaestus.workspaces.spi.WorkspaceProviderAccounts;
import java.util.Map;
import java.util.Objects;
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
    private final ConnectionSources sources;
    private final WorkspaceProviderAccounts providerAccounts;
    private final GitLabInstance instance;
    private final GitLabPreflightService preflight;

    public GitLabConnectionStrategy(
            ScmWorkspaceContentEraser contentEraser,
            ConnectionSources sources,
            WorkspaceProviderAccounts providerAccounts,
            GitLabInstance instance,
            GitLabPreflightService preflight) {
        this.contentEraser = contentEraser;
        this.sources = sources;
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
        String token = Objects.requireNonNull(request.token());
        String serverUrl = instance.require(null);
        long previousGroup = sources.findDisconnectedGitLabGroup(request.workspaceId(), serverUrl)
                .orElseThrow(
                        () -> new InvalidInputException(
                                "This workspace has no disconnected GitLab connection. Create a GitLab workspace to connect one."));
        var account = providerAccounts
                .providerAccount(request.workspaceId())
                .orElseThrow(() -> new InvalidInputException("This workspace no longer exists."));
        long groupId = preflight.resolveAccountId(token, serverUrl, account.accountLogin());
        if (groupId != previousGroup) {
            throw new InvalidInputException("The GitLab group has changed. Create a workspace for the new group.");
        }
        return new ConnectInitiation.ReconnectSource(new BearerToken(token, null), serverUrl);
    }

    @Override
    public ConnectFinalization finalizeConnect(ConnectionTarget target, Map<String, String> callbackParams) {
        return new ConnectFinalization.Failed(
                "GitLab has no vendor callback. You make a GitLab connection when you create a GitLab workspace.");
    }

    @Override
    public void eraseLocalData(IntegrationRef ref) {
        contentEraser.eraseWorkspaceScmMirror(ref.workspaceId());
    }
}
