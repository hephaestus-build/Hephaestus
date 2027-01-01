package de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.repository;

import de.tum.cit.aet.hephaestus.accounts.identities.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.context.connections.connection.ActiveConnections;
import de.tum.cit.aet.hephaestus.context.connections.connection.ActiveConnections.ConnectionStatus;
import de.tum.cit.aet.hephaestus.context.connections.connection.ConnectionFencingToken;
import de.tum.cit.aet.hephaestus.context.connections.integrations.AuthMode;
import de.tum.cit.aet.hephaestus.context.entities.items.scm.workspace.RepositoryIdentityLookup;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.RepositoryIdentity;
import de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.common.GitHubGraphQlClientProvider;
import de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.common.GitHubRepositoryNameParser;
import de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.common.GitHubSyncProperties;
import de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.graphql.model.GHRepository;
import java.util.Optional;
import lombok.RequiredArgsConstructor;
import org.springframework.graphql.client.ClientGraphQlResponse;
import org.springframework.graphql.client.HttpGraphQlClient;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionSynchronizationManager;

/**
 * Reads a repository's identity with a token-managed workspace's own token. An App installation grants its
 * repositories itself, so it is never asked here.
 */
@Component
@RequiredArgsConstructor
public class GitHubRepositoryIdentityLookup implements RepositoryIdentityLookup {
    private static final String QUERY_DOCUMENT = "GetRepository";

    /** The only origin the GraphQL client asks; a token for another origin is never sent through it. */
    static final String CLIENT_ORIGIN = "https://github.com";

    private final GitHubGraphQlClientProvider clients;
    private final ActiveConnections connections;
    private final ConnectionStatus connectionStatus;
    private final GitHubSyncProperties syncProperties;

    @Override
    public IntegrationKind kind() {
        return IntegrationKind.GITHUB;
    }

    /**
     * Empty unless GitHub names the repository to this workspace's token, with its id and current name, in a whole
     * and error-free answer. GitHub is asked only for the connection whose server was checked, and a token stored for
     * another server is never read. Changes no mirror.
     */
    @Override
    public Optional<RepositoryIdentity> resolve(long workspaceId, ConnectionFencingToken grant, String fullPath) {
        // A path that names no repository needs no credential read.
        if (GitHubRepositoryNameParser.parse(fullPath).isEmpty()) return Optional.empty();
        return connections
                .findForRequests(workspaceId, grant.connectionId())
                .filter(source -> source.fencingToken().equals(grant))
                .filter(source -> IntegrationKind.GITHUB.equals(source.kind())
                        && source.authMode() == AuthMode.ACCESS_TOKEN
                        && source.isAt(CLIENT_ORIGIN)
                        && connectionStatus.hasToken(workspaceId, grant.connectionId()))
                .flatMap(source -> resolve(
                        clients.forConnection(workspaceId, source.fencingToken(), syncProperties.graphqlTimeout()),
                        fullPath));
    }

    private Optional<RepositoryIdentity> resolve(HttpGraphQlClient client, String fullPath) {
        if (TransactionSynchronizationManager.isActualTransactionActive())
            throw new IllegalStateException("Repository lookup requires no active database transaction");
        var name = GitHubRepositoryNameParser.parse(fullPath).orElse(null);
        if (name == null) return Optional.empty();
        ClientGraphQlResponse response = client.documentName(QUERY_DOCUMENT)
                .variable("owner", name.owner())
                .variable("name", name.name())
                .execute()
                .block();
        // A refusal, a repository the token cannot see and a partial answer all confirm nothing.
        if (response == null || !response.isValid() || !response.getErrors().isEmpty()) return Optional.empty();
        GHRepository repository = response.field("repository").toEntity(GHRepository.class);
        if (repository == null) return Optional.empty();
        var databaseId = repository.getDatabaseId();
        String reportedPath = repository.getNameWithOwner();
        if (databaseId == null || reportedPath == null) return Optional.empty();
        return Optional.of(new RepositoryIdentity(databaseId.longValue(), reportedPath));
    }
}
