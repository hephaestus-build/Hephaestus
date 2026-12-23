package de.tum.cit.aet.hephaestus.work.scm.github.repository;

import de.tum.cit.aet.hephaestus.accounts.identity.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.connections.connection.SourceConnections;
import de.tum.cit.aet.hephaestus.connections.provider.AuthMode;
import de.tum.cit.aet.hephaestus.work.scm.github.common.GitHubGraphQlClientProvider;
import de.tum.cit.aet.hephaestus.work.scm.github.common.GitHubRepositoryNameParser;
import de.tum.cit.aet.hephaestus.work.scm.github.common.GitHubSyncProperties;
import de.tum.cit.aet.hephaestus.work.scm.github.graphql.model.GHRepository;
import de.tum.cit.aet.hephaestus.work.scm.workspace.RepositoryIdentityLookup;
import de.tum.cit.aet.hephaestus.work.spi.BootstrapRepositoryLookup;
import de.tum.cit.aet.hephaestus.work.spi.RepositoryIdentity;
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
public class GitHubRepositoryIdentityLookup implements RepositoryIdentityLookup, BootstrapRepositoryLookup {
    private static final String QUERY_DOCUMENT = "GetRepository";

    /** The only origin the GraphQL client asks; a token for another origin is never sent through it. */
    static final String CLIENT_ORIGIN = "https://github.com";

    private final GitHubGraphQlClientProvider clients;
    private final SourceConnections connections;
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
    public Optional<RepositoryIdentity> resolve(long workspaceId, String fullPath) {
        // A path that names no repository needs no credential read.
        if (GitHubRepositoryNameParser.parse(fullPath).isEmpty()) return Optional.empty();
        return connections
                .findForRequests(workspaceId)
                .filter(source -> source.kind() == IntegrationKind.GITHUB
                        && source.authMode() == AuthMode.ACCESS_TOKEN
                        && source.isAt(CLIENT_ORIGIN)
                        && connections.hasToken(workspaceId, IntegrationKind.GITHUB))
                .flatMap(source -> resolve(clients.forConnection(workspaceId, source.fencingToken()), fullPath));
    }

    @Override
    public Optional<RepositoryIdentity> resolve(String token, String fullPath) {
        return resolve(clients.withToken(token), fullPath);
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
                .block(syncProperties.graphqlTimeout());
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
