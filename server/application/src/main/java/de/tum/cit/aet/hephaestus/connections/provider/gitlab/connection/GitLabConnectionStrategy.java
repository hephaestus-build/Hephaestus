package de.tum.cit.aet.hephaestus.connections.provider.gitlab.connection;

import de.tum.cit.aet.hephaestus.accounts.identity.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.connections.provider.ConnectionStrategy;
import de.tum.cit.aet.hephaestus.connections.provider.CredentialBundle.BearerToken;
import de.tum.cit.aet.hephaestus.connections.provider.DisconnectEffects.ProviderStep;
import de.tum.cit.aet.hephaestus.connections.provider.gitlab.connection.GitLabConnectionRepository.DisconnectedRow;
import de.tum.cit.aet.hephaestus.platform.errors.InvalidInputException;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.platform.security.ScmOrigin;
import de.tum.cit.aet.hephaestus.workspaces.spi.WorkspaceRoots;
import java.util.Objects;
import java.util.Set;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Component;
import org.springframework.web.server.ResponseStatusException;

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
    private final WorkspaceRoots workspaces;
    private final ConfiguredGitLabInstance instance;
    private final GitLabTokenValidationService tokenValidation;

    public GitLabConnectionStrategy(
            GitLabConnectionRepository connections,
            WorkspaceRoots workspaces,
            ConfiguredGitLabInstance instance,
            GitLabTokenValidationService tokenValidation) {
        this.connections = connections;
        this.workspaces = workspaces;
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
        // The newest first. The ID names the group also after a rename, when its old path can belong to another group.
        ResponseStatusException refused = null;
        for (DisconnectedRow row : disconnected) {
            long groupId = ((GitLabConfig) row.config()).gitlabGroupId();
            try {
                var group = tokenValidation.account(token, serverUrl, groupId);
                return new ConnectInitiation.ReconnectSource(new BearerToken(token, null), row.id(), group.login());
            } catch (ResponseStatusException failure) {
                if (failure.getStatusCode() != HttpStatus.UNPROCESSABLE_CONTENT) throw failure;
                if (refused == null) refused = failure;
            }
        }
        throw Objects.requireNonNull(refused);
    }

    /** The group can have another path since the disconnect, and sync asks GitLab for the group by its path. */
    @Override
    public void reconnected(long workspaceId, ConnectInitiation.ReconnectSource source) {
        workspaces.renameAccount(workspaceId, source.account());
    }

    /** {@link GitLabResourceAdapter} removes the webhooks. It does not revoke the token. */
    @Override
    public Set<ProviderStep> stepsAfterDisconnect(boolean appInstallation) {
        return Set.of(ProviderStep.REVOKE_ACCESS_TOKEN);
    }
}
