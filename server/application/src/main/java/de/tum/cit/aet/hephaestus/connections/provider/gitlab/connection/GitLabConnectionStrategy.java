package de.tum.cit.aet.hephaestus.connections.provider.gitlab.connection;

import de.tum.cit.aet.hephaestus.accounts.identity.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.connections.connection.StoredConnectionQuery;
import de.tum.cit.aet.hephaestus.connections.provider.ConnectionStrategy;
import de.tum.cit.aet.hephaestus.connections.provider.DisconnectEffects.ProviderStep;
import de.tum.cit.aet.hephaestus.connections.provider.TokenCheck.Question;
import de.tum.cit.aet.hephaestus.platform.errors.InvalidInputException;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.platform.security.ScmOrigin;
import de.tum.cit.aet.hephaestus.workspaces.spi.WorkspaceRoots;
import java.util.List;
import java.util.Objects;
import java.util.Set;
import org.springframework.stereotype.Component;

/**
 * GitLab connection lifecycle strategy.
 *
 * <p>A GitLab connection is provisioned when its workspace is created, which checks the instance and the
 * token first. {@link #initiate} names the groups that a disconnected workspace had, and {@link GitLabTokenCheck}
 * finds the one that the new token reads.
 *
 * <p>{@link GitLabResourceAdapter} removes the webhooks with the token that the disconnect keeps for it. Then it revokes
 * the token at GitLab, if that is a group or project access token that no other connection holds. A personal access token
 * can serve other tools of its owner, so the owner revokes it.
 *
 * <p>Disconnect is GitLab's <b>only</b> erase trigger: unlike a GitHub App there is no vendor-side
 * uninstall signal for an access token.
 */
@ConditionalOnServerRole
@Component
public class GitLabConnectionStrategy implements ConnectionStrategy {

    private final StoredConnectionQuery connections;
    private final WorkspaceRoots workspaces;
    private final ConfiguredGitLabInstance instance;

    public GitLabConnectionStrategy(
            StoredConnectionQuery connections, WorkspaceRoots workspaces, ConfiguredGitLabInstance instance) {
        this.connections = connections;
        this.workspaces = workspaces;
        this.instance = instance;
    }

    @Override
    public IntegrationKind kind() {
        return IntegrationKind.GITLAB;
    }

    @Override
    public boolean reconnectsSource(boolean appInstallation) {
        return instance.isConfigured();
    }

    @Override
    public ConnectInitiation.CheckDisconnected initiate(InitiateRequest request) {
        String token = Objects.requireNonNull(request.token());
        String serverUrl = instance.require(null);
        var server = ScmOrigin.of(serverUrl);
        var disconnected = connections.findAll(request.workspaceId(), IntegrationKind.GITLAB).stream()
                .filter(row -> !row.active()
                        && row.config() instanceof GitLabConfig config
                        && ScmOrigin.of(config.serverUrl()).equals(server))
                .map(row -> new ConnectInitiation.Disconnected(
                        row.id(), new Question(serverUrl, token, row.config().providerAccountId(), List.of())))
                .toList();
        if (disconnected.isEmpty()) {
            throw new InvalidInputException(
                    "This workspace has no disconnected GitLab connection. Create a GitLab workspace to connect one.");
        }
        return new ConnectInitiation.CheckDisconnected(disconnected);
    }

    /** The group can have another path since the disconnect, and sync asks GitLab for the group by its path. */
    @Override
    public void reconnected(long workspaceId, String account) {
        workspaces.renameAccount(workspaceId, account);
    }

    /** The step of a person, unless the token ends with the connection ({@code EndingTokens}). */
    @Override
    public Set<ProviderStep> stepsAfterDisconnect(boolean appInstallation) {
        return Set.of(ProviderStep.REVOKE_ACCESS_TOKEN);
    }
}
