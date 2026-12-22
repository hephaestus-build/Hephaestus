package de.tum.cit.aet.hephaestus.connections.connection;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.reset;

import de.tum.cit.aet.hephaestus.accounts.identity.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.connections.ConnectionProblemAction;
import de.tum.cit.aet.hephaestus.connections.ConnectionProblemType;
import de.tum.cit.aet.hephaestus.connections.ConnectionState;
import de.tum.cit.aet.hephaestus.connections.access.CredentialBundle.BearerToken;
import de.tum.cit.aet.hephaestus.connections.connection.encryption.CredentialBundleConverter;
import de.tum.cit.aet.hephaestus.connections.provider.github.connection.GitHubPatConfig;
import de.tum.cit.aet.hephaestus.connections.provider.gitlab.connection.GitLabConfig;
import de.tum.cit.aet.hephaestus.connections.provider.outline.client.OutlineApiClient.OutlineIdentity;
import de.tum.cit.aet.hephaestus.connections.provider.outline.connection.OutlineConfig;
import de.tum.cit.aet.hephaestus.connections.provider.outline.credential.OutlineApiKeyClient;
import de.tum.cit.aet.hephaestus.connections.provider.slack.SlackConfig;
import de.tum.cit.aet.hephaestus.testconfig.AuditedRequestCheck;
import de.tum.cit.aet.hephaestus.testconfig.TestAuthUtils;
import de.tum.cit.aet.hephaestus.testconfig.WithAdminUser;
import de.tum.cit.aet.hephaestus.workspaces.AbstractWorkspaceIntegrationTest;
import de.tum.cit.aet.hephaestus.workspaces.AccountType;
import de.tum.cit.aet.hephaestus.workspaces.Workspace;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.HttpMethod;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.web.reactive.server.StatusAssertions;
import org.springframework.test.web.reactive.server.WebTestClient;

/** The server never offers an action that it then refuses: each one is read from the API and sent back to it. */
@TestPropertySource(
        properties = {
            "hephaestus.integration.outline.enabled=true",
            "hephaestus.integration.slack.client-id=test-slack-client-id-not-real"
        })
class ConnectionProblemActionIntegrationTest extends AbstractWorkspaceIntegrationTest {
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

    private Workspace workspace;

    @BeforeEach
    void setUp() {
        reset(outline);
        String suffix = UUID.randomUUID().toString();
        workspace = createWorkspace(
                "problem-" + suffix, "Problems", "problem-org", AccountType.ORG, persistUser("problem-" + suffix));
        lenient()
                .when(outline.validateToken(OUTLINE_URL, "replacement"))
                .thenAnswer(invocation -> new OutlineIdentity(TEAM, "Acme", "user-1"));
        lenient().when(outline.describeToken(anyString(), anyString())).thenReturn(Optional.empty());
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
        // The overview and the list serve the same decision.
        assertThat(get("/connections/catalog", IntegrationCatalogEntryDTO[].class))
                .filteredOn(entry -> entry.kind() == connection.getKind())
                .extracting(IntegrationCatalogEntryDTO::problem)
                .containsExactly(problem);
        assertThat(get("/connections", ConnectionSummaryDTO[].class))
                .extracting(ConnectionSummaryDTO::problem)
                .containsExactly(problem);

        take(problem.action(), connection);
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
                if (connection.getKind() == IntegrationKind.GITLAB) {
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
        Connection connection = new Connection(workspace.getId(), config.kind(), config);
        ConnectionFixtures.reachState(connection, ConnectionState.ACTIVE);
        var writer = unreadable ? new CredentialBundleConverter("z".repeat(32)) : converter;
        connection.setCredentials(new BearerToken("old", null), writer);
        connection.reportProblem(reported, FOUND.minusSeconds(unreadable ? 60 : 0));
        if (unreadable) connection.markCredentialRotationFailed(FOUND);
        return connections.saveAndFlush(connection);
    }
}
