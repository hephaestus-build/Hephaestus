package de.tum.cit.aet.hephaestus.connections.provider.gitlab.connection;

import de.tum.cit.aet.hephaestus.accounts.identity.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.connections.provider.ConnectionStrategy;
import de.tum.cit.aet.hephaestus.connections.provider.CredentialBundle.BearerToken;
import de.tum.cit.aet.hephaestus.connections.provider.DisconnectEffects.ProviderStep;
import de.tum.cit.aet.hephaestus.connections.provider.gitlab.connection.GitLabConnectionRepository.DisconnectedRow;
import de.tum.cit.aet.hephaestus.platform.errors.InvalidInputException;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.platform.security.ScmOrigin;
import de.tum.cit.aet.hephaestus.workspaces.spi.WorkspaceProviderAccounts;
import java.util.Objects;
import java.util.Set;
import org.springframework.stereotype.Component;

/**
 * GitLab connection lifecycle strategy.
 *
 * <p>A GitLab connection is provisioned when its workspace is created, which checks the instance and the
 * token first. {@link #initiate} reconnects a disconnected workspace to that same group with a freshly
 * verified token.
 *
 * <p>The durable resource removal cannot revoke the PAT itself (GitLab PATs are revocable only from the
 * user's profile page — there is no third-party revoke API), but it DOES tear down the group
 * webhook we registered on connect, using the PAT it reads before the disconnect clears it.
 *
 * <p>Disconnect is GitLab's <b>only</b> erase trigger: unlike a GitHub App there is no vendor-side
 * uninstall signal for a PAT.
 */
@ConditionalOnServerRole
@Component
public class GitLabConnectionStrategy implements ConnectionStrategy {

    private final GitLabConnectionRepository connections;
    private final WorkspaceProviderAccounts providerAccounts;
    private final ConfiguredGitLabInstance instance;
    private final GitLabTokenValidationService tokenValidation;

    public GitLabConnectionStrategy(
            GitLabConnectionRepository connections,
            WorkspaceProviderAccounts providerAccounts,
            ConfiguredGitLabInstance instance,
            GitLabTokenValidationService tokenValidation) {
        this.connections = connections;
        this.providerAccounts = providerAccounts;
        this.instance = instance;
        this.tokenValidation = tokenValidation;
    }

    @Override
    public IntegrationKind kind() {
        return IntegrationKind.GITLAB;
    }

    @Override
    public boolean reconnectsSource() {
        return true;
    }

    @Override
    public ConnectInitiation.ReconnectSource initiate(InitiateRequest request) {
        String token = Objects.requireNonNull(request.token());
        String serverUrl = instance.require(null);
        var server = ScmOrigin.of(serverUrl);
        var disconnected = connections.findDisconnected(request.workspaceId()).stream()
                .filter(row -> row.config() instanceof GitLabConfig config
                        && ScmOrigin.of(config.serverUrl()).equals(server))
                .toList();
        if (disconnected.isEmpty()) {
            throw new InvalidInputException(
                    "This workspace has no disconnected GitLab connection. Create a GitLab workspace to connect one.");
        }
        var account = providerAccounts
                .providerAccount(request.workspaceId())
                .orElseThrow(() -> new InvalidInputException("This workspace no longer exists."));
        long groupId = tokenValidation.resolveAccountId(token, serverUrl, account.accountLogin());
        long connectionId = disconnected.stream()
                .filter(row -> row.config() instanceof GitLabConfig config && config.gitlabGroupId() == groupId)
                .map(DisconnectedRow::id)
                .findFirst()
                .orElseThrow(() -> new InvalidInputException(
                        "The GitLab group has changed. Create a workspace for the new group."));
        return new ConnectInitiation.ReconnectSource(new BearerToken(token, null), connectionId);
    }

    /** {@link GitLabResourceAdapter} removes the webhooks. It does not revoke the token. */
    @Override
    public Set<ProviderStep> stepsAfterDisconnect(boolean appInstallation) {
        return Set.of(ProviderStep.REVOKE_ACCESS_TOKEN);
    }
}
