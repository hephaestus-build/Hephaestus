package de.tum.cit.aet.hephaestus.context.integrations.github.connections.client;

import static org.assertj.core.api.Assertions.assertThat;

import de.tum.cit.aet.hephaestus.accounts.identities.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.context.connections.connection.Connection;
import de.tum.cit.aet.hephaestus.context.connections.connection.ConnectionFixtures;
import de.tum.cit.aet.hephaestus.context.connections.connection.ConnectionProblemType;
import de.tum.cit.aet.hephaestus.context.connections.connection.ConnectionRepository;
import de.tum.cit.aet.hephaestus.context.connections.connection.ConnectionService;
import de.tum.cit.aet.hephaestus.context.connections.connection.ConnectionState;
import de.tum.cit.aet.hephaestus.context.connections.connection.ReplaceToken;
import de.tum.cit.aet.hephaestus.context.integrations.github.connections.GitHubCalls;
import de.tum.cit.aet.hephaestus.context.integrations.github.connections.connection.GitHubPatConfig;
import de.tum.cit.aet.hephaestus.context.queries.workspace.SyncTargetProvider;
import de.tum.cit.aet.hephaestus.organizations.workspaces.AbstractWorkspaceIntegrationTest;
import de.tum.cit.aet.hephaestus.organizations.workspaces.AccountType;
import de.tum.cit.aet.hephaestus.organizations.workspaces.WorkspaceRepository;
import de.tum.cit.aet.hephaestus.testconfig.ScriptedGitHub;
import de.tum.cit.aet.hephaestus.testconfig.WorkspaceTestFixtures;
import java.time.Duration;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.graphql.client.HttpGraphQlClient;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.web.reactive.function.client.ClientResponse;
import reactor.core.publisher.Mono;

class GitHubCredentialRefusalIntegrationTest extends AbstractWorkspaceIntegrationTest {
    @Autowired
    private ConnectionRepository repository;

    @Autowired
    private ConnectionService connections;

    @Autowired
    private ReplaceToken tokenReplacement;

    @Autowired
    private WorkspaceRepository workspaces;

    @Autowired
    private GitHubCalls gitHub;

    @Autowired
    private SyncTargetProvider syncTargets;

    @Test
    void shouldPauseTheSyncOfAStoredTokenThatGitHubRefusesUntilItIsReplaced() {
        long workspace = workspaceWithToken("ghp-refused");

        // A 403 (an organization policy, a missing scope) refuses one call, not the token.
        call(client(workspace), HttpStatus.FORBIDDEN, () -> {});
        assertThat(syncTargets.isScopeActiveForSync(workspace, IntegrationKind.GITHUB))
                .isTrue();
        assertThat(problems(workspace)).isEmpty();

        call(client(workspace), HttpStatus.UNAUTHORIZED, () -> {});

        assertThat(problems(workspace)).containsExactly(ConnectionProblemType.CREDENTIAL_REFUSED);
        assertThat(syncTargets.getSyncSession(workspace, IntegrationKind.GITHUB))
                .isEmpty();
        assertThat(syncTargets.isScopeActiveForSync(workspace, IntegrationKind.GITHUB))
                .isFalse();

        ConnectionFixtures.storeToken(
                tokenReplacement, repository, workspace, IntegrationKind.GITHUB, "ghp-replacement");

        assertThat(problems(workspace)).isEmpty();
        assertThat(syncTargets.getSyncSession(workspace, IntegrationKind.GITHUB))
                .isPresent();
    }

    @Test
    void shouldKeepAReplacementTokenWhenGitHubRefusesTheTokenItReplaced() {
        long workspace = workspaceWithToken("ghp-old");

        call(
                client(workspace),
                HttpStatus.UNAUTHORIZED,
                () -> ConnectionFixtures.storeToken(
                        tokenReplacement, repository, workspace, IntegrationKind.GITHUB, "ghp-new"));

        assertThat(problems(workspace)).isEmpty();
        assertThat(syncTargets.isScopeActiveForSync(workspace, IntegrationKind.GITHUB))
                .isTrue();
    }

    private long workspaceWithToken(String token) {
        var workspace = workspaces.save(WorkspaceTestFixtures.activeWorkspace("github-pat-" + UUID.randomUUID()));
        var connection = new Connection(workspace.getId(), IntegrationKind.GITHUB, new GitHubPatConfig(null));
        ConnectionFixtures.confirmRoot(
                connection,
                new Connection.Root(42L, AccountType.ORG, Objects.requireNonNull(workspace.getAccountLogin()), null));
        ConnectionFixtures.reachState(connection, ConnectionState.ACTIVE);
        repository.save(connection);
        ConnectionFixtures.storeToken(tokenReplacement, repository, workspace.getId(), IntegrationKind.GITHUB, token);
        return workspace.getId();
    }

    private HttpGraphQlClient client(long workspace) {
        return gitHub.ofWorkspace(workspace).graphQl(Duration.ofSeconds(10));
    }

    /** Sends the call through the client's own filters. GitHub's answer is stubbed at the transport. */
    private static void call(HttpGraphQlClient client, HttpStatus status, Runnable whileItIsOnItsWay) {
        ScriptedGitHub.answering(
                        client,
                        request -> Mono.fromSupplier(() -> {
                            whileItIsOnItsWay.run();
                            return ClientResponse.create(status)
                                    .header(HttpHeaders.CONTENT_TYPE, MediaType.APPLICATION_JSON_VALUE)
                                    .body("{\"message\":\"Bad credentials\"}")
                                    .build();
                        }))
                .document("query { viewer { login } }")
                .execute()
                .onErrorResume(error -> Mono.empty())
                .block();
    }

    private Set<ConnectionProblemType> problems(long workspace) {
        return ConnectionFixtures.problemsOf(
                connections.findActive(workspace, IntegrationKind.GITHUB).orElseThrow());
    }
}
