package de.tum.cit.aet.hephaestus.context.integrations.gitlab.connections.connection;

import de.tum.cit.aet.hephaestus.accounts.identities.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.context.connections.connection.StoredConnectionQuery;
import de.tum.cit.aet.hephaestus.context.connections.integrations.ConnectionStrategy;
import de.tum.cit.aet.hephaestus.context.connections.integrations.DisconnectEffects.ProviderStep;
import de.tum.cit.aet.hephaestus.context.connections.integrations.TokenCheck.Question;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.platform.web.errors.InvalidInputException;
import java.util.List;
import java.util.Objects;
import java.util.Set;
import org.springframework.stereotype.Component;

/**
 * GitLab connection lifecycle strategy.
 *
 * <p>For a reconnect, {@link #initiate} lists the disconnected groups on the declared servers. The controller
 * selects the requested connection before it checks the token.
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
    private final GitLabServers servers;

    public GitLabConnectionStrategy(StoredConnectionQuery connections, GitLabServers servers) {
        this.connections = connections;
        this.servers = servers;
    }

    @Override
    public IntegrationKind kind() {
        return IntegrationKind.GITLAB;
    }

    @Override
    public boolean reconnectsSource(boolean appInstallation) {
        return servers.isConfigured();
    }

    @Override
    public ConnectInitiation.CheckDisconnected initiate(InitiateRequest request) {
        String token = Objects.requireNonNull(request.token());
        servers.requireConfigured();
        var disconnected = connections.findAll(request.workspaceId(), IntegrationKind.GITLAB).stream()
                .filter(row -> !row.active() && row.config() instanceof GitLabConfig)
                .flatMap(row -> servers.find(((GitLabConfig) row.config()).serverUrl()).stream()
                        .map(serverUrl -> new ConnectInitiation.Disconnected(
                                row.id(),
                                new Question(serverUrl, token, row.config().providerAccountId(), List.of()))))
                .toList();
        if (disconnected.isEmpty()) {
            throw new InvalidInputException(
                    "This workspace has no disconnected GitLab connection. Give a group path to connect a new group.");
        }
        return new ConnectInitiation.CheckDisconnected(disconnected);
    }

    /** The step of a person, unless the token ends with the connection ({@code EndingTokens}). */
    @Override
    public Set<ProviderStep> stepsAfterDisconnect(boolean appInstallation) {
        return Set.of(ProviderStep.REVOKE_ACCESS_TOKEN);
    }
}
