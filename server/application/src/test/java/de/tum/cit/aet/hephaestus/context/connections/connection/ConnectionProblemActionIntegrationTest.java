package de.tum.cit.aet.hephaestus.context.connections.connection;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.reset;

import de.tum.cit.aet.hephaestus.accounts.identities.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.context.connections.connection.encryption.CredentialBundleConverter;
import de.tum.cit.aet.hephaestus.context.connections.integrations.ConnectionConfig;
import de.tum.cit.aet.hephaestus.context.connections.integrations.CredentialBundle.BearerToken;
import de.tum.cit.aet.hephaestus.context.integrations.github.connections.connection.GitHubPatConfig;
import de.tum.cit.aet.hephaestus.context.integrations.gitlab.connections.connection.GitLabConfig;
import de.tum.cit.aet.hephaestus.context.integrations.gitlab.entities.items.project.ConnectedProjectFixtures;
import de.tum.cit.aet.hephaestus.context.integrations.gitlab.entities.items.project.ConnectedProjectRepository;
import de.tum.cit.aet.hephaestus.context.integrations.outline.connections.client.OutlineApiClient.OutlineIdentity;
import de.tum.cit.aet.hephaestus.context.integrations.outline.connections.connection.OutlineConfig;
import de.tum.cit.aet.hephaestus.context.integrations.outline.connections.credential.OutlineApiKeyClient;
import de.tum.cit.aet.hephaestus.context.integrations.slack.connections.SlackConfig;
import de.tum.cit.aet.hephaestus.organizations.workspaces.AccountType;
import de.tum.cit.aet.hephaestus.organizations.workspaces.Workspace;
import de.tum.cit.aet.hephaestus.platform.security.SystemSecrets;
import de.tum.cit.aet.hephaestus.testconfig.AuditedRequestCheck;
import de.tum.cit.aet.hephaestus.testconfig.TestAuthUtils;
import de.tum.cit.aet.hephaestus.testconfig.WithAdminUser;
import de.tum.cit.aet.hephaestus.testconfig.WorkFixtures;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ThreadLocalRandom;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.HttpMethod;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.test.web.reactive.server.StatusAssertions;
import org.springframework.test.web.reactive.server.WebTestClient;

/** The server never offers an action that it then refuses: each one is read from the API and sent back to it. */
class ConnectionProblemActionIntegrationTest extends OfferedToolsIntegrationTest {
    private static final Instant FOUND = Instant.parse("2026-09-05T08:00:00Z");
    private static final String OUTLINE_URL = "https://outline.example.test";
    private static final String TEAM = "outline-team";

    private static final List<ConnectionConfig> CONFIGS = List.of(
            new GitHubPatConfig(null),
            new GitLabConfig("https://gitlab.invalid", 42L, null),
            new SlackConfig("T1", "Acme", null),
            new OutlineConfig(OUTLINE_URL, TEAM));

    @Autowired
    private WebTestClient webTestClient;

    @Autowired
    private ConnectionRepository connections;

    @Autowired
    private CredentialBundleConverter converter;

    @Autowired
    private OutlineApiKeyClient outline;

    @Autowired
    private ConnectionProblemService connectionProblemService;

    @Autowired
    private ConnectedProjectRepository projects;

    @Autowired
    private SystemSecrets secrets;

    private Workspace workspace;

    @BeforeEach
    void setUp() {
        connections = fixtureSql.asWorkspaceCaller(connections);
        projects = fixtureSql.asWorkspaceCaller(projects);
        connectionProblemService = fixtureSql.asWorkspaceCaller(connectionProblemService);
        reset(outline);
        String suffix = UUID.randomUUID().toString();
        workspace = createWorkspaceFor("problem-" + suffix);
        lenient()
                .when(outline.validateToken(OUTLINE_URL, "replacement"))
                .thenAnswer(invocation -> new OutlineIdentity(TEAM, "Acme", "user-1"));
        lenient().when(outline.describeToken(anyString(), anyString())).thenReturn(Optional.empty());
    }

    private Workspace createWorkspaceFor(String name) {
        return createWorkspace(name, "Problems", "problem-org", AccountType.ORG, persistUser(name));
    }

    @AfterEach
    void resetOutline() {
        reset(outline);
    }

    /** Each credential that an admin can store, with each problem that it can have. */
    static List<Arguments> offeredActions() {
        var cases = new ArrayList<Arguments>();
        for (ConnectionConfig config : CONFIGS) {
            // The unreadable credential comes first, also when the provider refused it before.
            cases.add(Arguments.of(config, ConnectionProblemType.CREDENTIAL_REFUSED, true));
            cases.add(Arguments.of(config, ConnectionProblemType.CREDENTIAL_REFUSED, false));
            cases.add(Arguments.of(config, ConnectionProblemType.CREDENTIAL_EXPIRING, false));
            cases.add(Arguments.of(config, ConnectionProblemType.PROVIDER_SUSPENDED, false));
        }
        return cases;
    }

    @ParameterizedTest
    @MethodSource("offeredActions")
    @WithAdminUser
    void shouldAcceptEachActionThatItOffers(
            ConnectionConfig config, ConnectionProblemType reported, boolean unreadable) {
        ensureAdminMembership(workspace);
        Connection connection = connection(config, reported, unreadable);

        ConnectionProblemDTO problem = Objects.requireNonNull(detail(connection).problem());
        assertThat(problem.since()).isEqualTo(FOUND);
        assertThat(problem.repair()).isNotBlank();
        // The overview and the list serve the same decision.
        assertThat(get("/connections/catalog", IntegrationCatalogEntryDTO[].class))
                .filteredOn(entry -> connection.getId().equals(entry.connectionId()))
                .extracting(IntegrationCatalogEntryDTO::problem)
                .containsExactly(problem);
        assertThat(get("/connections", ConnectionDetailDTO[].class))
                .extracting(ConnectionDetailDTO::problem)
                .containsExactly(problem);

        take(problem.action(), connection);
    }

    @Test
    @WithAdminUser
    void shouldNameTheProjectsWithoutAWebhookUntilTheProviderRefusesNone() {
        ensureAdminMembership(workspace);
        long first = ThreadLocalRandom.current().nextLong(1L << 40, 1L << 50);
        var connection = gitLab(workspace);
        ConnectionFencingToken token = connection.fencingToken();
        monitor(connection, "acme/web", first);
        monitor(connection, "acme/api", first + 1);
        monitor(connection, "acme/docs", first + 2);
        // Another workspace can monitor the same project under a name that is only its own.
        monitor(gitLab(createWorkspaceFor("other-" + UUID.randomUUID())), "other/web", first);

        // The last project is no longer monitored, so nobody names it.
        connectionProblemService.reportUnconfirmedWebhooks(
                token, workspace.getId(), Set.of(first, first + 1, first + 3), true);
        var found = Objects.requireNonNull(detail(connection).problem());
        assertThat(found.type()).isEqualTo(ConnectionProblemType.WEBHOOK_UNAVAILABLE);
        assertThat(found.repair()).contains("Maintainer role").doesNotContain("acme/", "other/");
        assertThat(found.projects()).containsExactly("acme/api", "acme/web");
        assertThat(get("/connections/catalog", IntegrationCatalogEntryDTO[].class))
                .filteredOn(entry -> connection.getId().equals(entry.connectionId()))
                .extracting(IntegrationCatalogEntryDTO::problem)
                .containsExactly(found);
        assertThat(get("/connections", ConnectionDetailDTO[].class))
                .extracting(ConnectionDetailDTO::problem)
                .containsExactly(found);

        connectionProblemService.reportUnconfirmedWebhooks(token, workspace.getId(), Set.of(first), true);
        var changed = Objects.requireNonNull(detail(connection).problem());
        assertThat(changed.projects()).containsExactly("acme/web");
        assertThat(changed.since()).isEqualTo(found.since());

        connectionProblemService.reportUnconfirmedWebhooks(token, workspace.getId(), Set.of(), true);
        assertThat(Objects.requireNonNull(detail(connection).problem()).projects())
                .isNull();

        connectionProblemService.observeWebhooks(
                token, workspace.getId(), ConnectionProblemType.WEBHOOK_UNAVAILABLE, true);
        assertThat(detail(connection).problem()).isNull();
    }

    private Connection gitLab(Workspace owner) {
        var connection = new Connection(
                owner.getId(), IntegrationKind.GITLAB, new GitLabConfig("https://gitlab.invalid", 42L, null));
        ConnectionFixtures.reachState(connection, ConnectionState.ACTIVE);
        return connections.saveAndFlush(connection);
    }

    private void monitor(Connection owner, String name, long nativeId) {
        projects.saveAndFlush(
                ConnectedProjectFixtures.connected(owner.getWorkspaceId(), owner.getId(), name, nativeId));
    }

    /** The one request that each action stands for. */
    private void take(ConnectionProblemAction action, Connection connection) {
        switch (action) {
            case REPLACE_TOKEN -> {
                var answer = send(
                        HttpMethod.PUT,
                        "/connections/" + connection.getId() + "/token",
                        Map.of("token", "replacement"));
                // No GitLab answers here, so the server reports 502 after it accepted the action. A refusal is a 409.
                if (IntegrationKind.GITLAB.equals(connection.getKind())) {
                    answer.isEqualTo(HttpStatus.BAD_GATEWAY).expectBody(Void.class);
                    return;
                }
                answer.isNoContent().expectBody(Void.class);
                assertThat(connections.findByWorkspaceId(workspace.getId()))
                        .singleElement()
                        .satisfies(stored -> {
                            assertThat(stored.credentials(converter)).contains(new BearerToken("replacement", null));
                            assertThat(stored.getCredentialsReencryptionFailedAt())
                                    .isNull();
                        });
            }
            case RECONNECT -> {
                // Rotate the app secret before the admin reconnects.
                if (connection.getConfig() instanceof SlackConfig slack)
                    send(
                                    HttpMethod.PATCH,
                                    "/integration-apps/" + slack.oauthAppId(),
                                    Map.of("version", 1, "clientSecret", "secret"))
                            .isOk()
                            .expectBody(Void.class);
                send(HttpMethod.POST, "/connections", Map.of("kind", connection.getKind()))
                        .isOk()
                        .expectBody()
                        .jsonPath("$.nextAction")
                        .isNotEmpty();
                // The request only starts the sign-in at the provider. The callback changes the connection and
                // writes the audit row.
                assertThat(connections.findByWorkspaceId(workspace.getId()))
                        .singleElement()
                        .extracting(Connection::getVersion)
                        .isEqualTo(connection.getVersion());
                AuditedRequestCheck.acceptUnchanged(ConnectionController.class, "createConnection");
            }
            // An admin does these at the provider or with the operator, so no request can refuse them.
            case RESTORE_AT_PROVIDER, GRANT_WEBHOOK_ACCESS, ASK_OPERATOR -> {}
        }
    }

    private StatusAssertions send(HttpMethod method, String path, Map<String, ?> body) {
        return webTestClient
                .method(method)
                .uri("/workspaces/{slug}" + path, workspace.getWorkspaceSlug())
                .headers(TestAuthUtils.withCurrentUser())
                .contentType(MediaType.APPLICATION_JSON)
                .bodyValue(body)
                .exchange()
                .expectStatus();
    }

    private ConnectionDetailDTO detail(Connection connection) {
        return get("/connections/" + connection.getId(), ConnectionDetailDTO.class);
    }

    private <T> T get(String path, Class<T> type) {
        return Objects.requireNonNull(webTestClient
                .get()
                .uri("/workspaces/{slug}" + path, workspace.getWorkspaceSlug())
                .headers(TestAuthUtils.withCurrentUser())
                .exchange()
                .expectStatus()
                .isOk()
                .expectBody(type)
                .returnResult()
                .getResponseBody());
    }

    private Connection connection(ConnectionConfig config, ConnectionProblemType reported, boolean unreadable) {
        Connection connection = config instanceof SlackConfig slack
                ? ConnectionFixtures.slack(workspace.getId(), slack)
                : new Connection(workspace.getId(), config.kind(), config);
        if (config instanceof SlackConfig)
            WorkFixtures.slackApp(workspace.getId()).signWith(secrets, "test-signing-key");
        ConnectionFixtures.reachState(connection, ConnectionState.ACTIVE);
        var writer = unreadable ? new CredentialBundleConverter("z".repeat(32)) : converter;
        connection.setCredentials(new BearerToken("old", null), writer);
        connection.reportProblem(reported, FOUND.minusSeconds(unreadable ? 60 : 0));
        if (unreadable) connection.markCredentialRotationFailed(FOUND);
        return connections.saveAndFlush(connection);
    }
}
