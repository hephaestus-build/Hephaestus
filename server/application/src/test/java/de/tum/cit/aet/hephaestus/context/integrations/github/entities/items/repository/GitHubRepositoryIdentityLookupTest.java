package de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.repository;

import static de.tum.cit.aet.hephaestus.context.connections.connection.ActiveConnectionFixtures.gitHubApp;
import static de.tum.cit.aet.hephaestus.context.connections.connection.ActiveConnectionFixtures.gitHubToken;
import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import de.tum.cit.aet.hephaestus.context.connections.connection.ActiveConnections;
import de.tum.cit.aet.hephaestus.context.connections.connection.ActiveConnections.ConnectionStatus;
import de.tum.cit.aet.hephaestus.context.connections.connection.ConnectionFencingToken;
import de.tum.cit.aet.hephaestus.context.entities.items.scm.common.FragmentMergingDocumentSource;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.RepositoryIdentity;
import de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.common.GitHubGraphQlClientProvider;
import de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.common.GitHubSyncProperties;
import de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.graphql.GitHubGraphQlFragments;
import de.tum.cit.aet.hephaestus.testconfig.BaseUnitTest;
import java.time.Duration;
import java.util.List;
import java.util.Optional;
import java.util.concurrent.atomic.AtomicInteger;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.core.io.ClassPathResource;
import org.springframework.graphql.client.HttpGraphQlClient;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.web.reactive.function.client.ClientResponse;
import org.springframework.web.reactive.function.client.WebClient;
import reactor.core.publisher.Mono;

class GitHubRepositoryIdentityLookupTest extends BaseUnitTest {
    private static final ConnectionFencingToken GRANT =
            gitHubToken(7L, "https://github.com").fencingToken();
    private static final long WORKSPACE_ID = 41L;

    private final GitHubGraphQlClientProvider clients = mock(GitHubGraphQlClientProvider.class);
    private final ActiveConnections connections = mock(ActiveConnections.class);

    private final ConnectionStatus connectionStatus = mock();
    private final GitHubSyncProperties properties = mock(GitHubSyncProperties.class);
    private final AtomicInteger requests = new AtomicInteger();

    private GitHubRepositoryIdentityLookup lookup(@Nullable String serverUrl, String answer) {
        // Shared by every case; a refused case never reaches some of them.
        var connection = gitHubToken(7L, serverUrl == null ? "https://github.com" : serverUrl);
        lenient().when(connections.findForRequests(WORKSPACE_ID, 7L)).thenReturn(Optional.of(connection));
        lenient().when(connectionStatus.hasToken(WORKSPACE_ID, 7L)).thenReturn(true);
        lenient().when(properties.graphqlTimeout()).thenReturn(Duration.ofSeconds(5));
        lenient()
                .when(clients.forConnection(eq(WORKSPACE_ID), eq(connection.fencingToken()), any()))
                .thenReturn(client(answer));
        return new GitHubRepositoryIdentityLookup(clients, connections, connectionStatus, properties);
    }

    @Test
    void shouldConfirmTheIdAndCurrentNameGitHubReportsToTheTokenItsConnectionStores() {
        var lookup = lookup(null, """
                {"data":{"repository":{"id":"R_kgDO","databaseId":2147483647,
                  "nameWithOwner":"Shared-Org/Private-Repository","isPrivate":true}}}
                """);

        assertThat(lookup.resolve(WORKSPACE_ID, GRANT, "shared-org/private-repository"))
                .contains(new RepositoryIdentity(2_147_483_647L, "Shared-Org/Private-Repository"));
        assertThat(requests).hasValue(1);
        // Only the connection whose server was checked is asked, so the scope is not resolved again.
        verify(clients, never()).forScope(anyLong(), any());
    }

    @ParameterizedTest
    @ValueSource(
            strings = {
                // The token cannot see the repository.
                """
                {"data":{"repository":null},"errors":[{"type":"NOT_FOUND","path":["repository"],
                  "message":"Could not resolve to a Repository with the name 'shared-org/private-repository'."}]}
                """,
                // A refusal with nothing else.
                """
                {"data":null,"errors":[{"type":"FORBIDDEN","message":"Resource not accessible by personal access token"}]}
                """,
                // A partial answer: a repository alongside an error.
                """
                {"data":{"repository":{"databaseId":9101,"nameWithOwner":"shared-org/private-repository"}},
                 "errors":[{"type":"RATE_LIMITED","message":"partial"}]}
                """,
                // No id, or no name, confirms nothing.
                """
                {"data":{"repository":{"nameWithOwner":"shared-org/private-repository"}}}
                """,
                """
                {"data":{"repository":{"databaseId":9101}}}
                """
            })
    void shouldConfirmNothingFromARefusedPartialOrIncompleteAnswer(String answer) {
        assertThat(lookup(null, answer).resolve(WORKSPACE_ID, GRANT, "shared-org/private-repository"))
                .isEmpty();
        assertThat(requests).hasValue(1);
    }

    @Test
    void shouldRejectTheDestinationForAnotherServer() {
        var lookup = lookup("https://github.enterprise.example.test", """
                {"data":{"repository":{"databaseId":9101,"nameWithOwner":"shared-org/private-repository"}}}
                """);

        assertThat(lookup.resolve(WORKSPACE_ID, GRANT, "shared-org/private-repository"))
                .isEmpty();
        verify(connectionStatus, never()).hasToken(anyLong(), anyLong());
        verifyNoInteractions(clients);
    }

    @Test
    void shouldAskNothingWithoutAStoredToken() {
        var lookup = lookup(null, """
                {"data":{"repository":{"databaseId":9101,"nameWithOwner":"shared-org/private-repository"}}}
                """);
        when(connectionStatus.hasToken(WORKSPACE_ID, 7L)).thenReturn(false);

        assertThat(lookup.resolve(WORKSPACE_ID, GRANT, "shared-org/private-repository"))
                .isEmpty();
        verifyNoInteractions(clients);
    }

    @Test
    void shouldAskNothingForAWorkspaceThatGitHubGrantsItsRepositoriesThroughAnApp() {
        var lookup = lookup(null, "{}");
        when(connections.findForRequests(WORKSPACE_ID, 7L)).thenReturn(Optional.of(gitHubApp(7L, 5L)));

        assertThat(lookup.resolve(WORKSPACE_ID, GRANT, "shared-org/private-repository"))
                .isEmpty();
        verifyNoInteractions(clients);
    }

    @Test
    void shouldNotAskForAPathThatNamesNoRepository() {
        var lookup = lookup(null, """
                {"data":{"repository":{"databaseId":9101,"nameWithOwner":"shared-org/private-repository"}}}
                """);

        assertThat(lookup.resolve(WORKSPACE_ID, GRANT, "shared-org")).isEmpty();
        verifyNoInteractions(connections);
        verifyNoInteractions(clients);
    }

    private HttpGraphQlClient client(String answer) {
        return HttpGraphQlClient.builder(WebClient.builder().exchangeFunction(request -> {
                    requests.incrementAndGet();
                    return Mono.just(ClientResponse.create(HttpStatus.OK)
                            .header(HttpHeaders.CONTENT_TYPE, MediaType.APPLICATION_JSON_VALUE)
                            .body(answer)
                            .build());
                }))
                .url("https://api.github.com/graphql")
                .documentSource(new FragmentMergingDocumentSource(
                        List.of(
                                new ClassPathResource("graphql/github/operations/"),
                                new ClassPathResource("graphql/github/fragments/")),
                        List.of(".graphql", ".gql"),
                        List.of(
                                new ClassPathResource(GitHubGraphQlFragments.ACTOR_FRAGMENTS_RESOURCE),
                                new ClassPathResource(GitHubGraphQlFragments.COMMIT_ENRICHMENT_FIELDS_RESOURCE))))
                .build();
    }
}
