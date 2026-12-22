package de.tum.cit.aet.hephaestus.connections.outline;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.tuple;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.reset;
import static org.mockito.Mockito.verify;

import de.tum.cit.aet.hephaestus.accounts.identity.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.connections.api.ApiCredentialProvider.BearerToken;
import de.tum.cit.aet.hephaestus.connections.api.HookSet;
import de.tum.cit.aet.hephaestus.connections.api.IntegrationState;
import de.tum.cit.aet.hephaestus.connections.connection.Connection;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionFixtures;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionHookFixtures;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionHooks;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionRepository;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionService;
import de.tum.cit.aet.hephaestus.connections.connection.CredentialBundleConverter;
import de.tum.cit.aet.hephaestus.connections.outline.OutlineApiClient.OutlineIdentity;
import de.tum.cit.aet.hephaestus.testconfig.TestAuthUtils;
import de.tum.cit.aet.hephaestus.testconfig.WithAdminUser;
import de.tum.cit.aet.hephaestus.testconfig.WithMentorUser;
import de.tum.cit.aet.hephaestus.work.scm.domain.user.User;
import de.tum.cit.aet.hephaestus.workspaces.AbstractWorkspaceIntegrationTest;
import de.tum.cit.aet.hephaestus.workspaces.AccountType;
import de.tum.cit.aet.hephaestus.workspaces.Membership.WorkspaceRole;
import de.tum.cit.aet.hephaestus.workspaces.Workspace;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.CyclicBarrier;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.function.Consumer;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.HttpStatusCode;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.web.reactive.server.WebTestClient;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * Proof for {@link OutlineConnectionAdminController}: the secret-adjacent
 * {@code /connections/outline/token} endpoints (the health snapshot and manual reconcile trigger were
 * absorbed into the unified sync-observability API — see
 * {@code de.tum.cit.aet.hephaestus.integration.core.sync.api.SyncControllerIntegrationTest} for that
 * authorization coverage). The controller is guarded by a class-level
 * {@code @RequireAtLeastWorkspaceAdmin}; this test pins that a workspace MEMBER is refused (403) while a
 * workspace ADMIN is admitted (200), so a future refactor dropping the annotation cannot ship silently.
 * The key replacement is proved here end to end, on the rows it writes; the probe's behaviour lives in
 * {@link OutlineConnectionAdminServiceTest}.
 */
@TestPropertySource(
        properties = {
            "hephaestus.integration.outline.enabled=true",
            "hephaestus.integration.outline.allowed-origins=https://wiki.example.com"
        })
class OutlineConnectionAdminControllerIntegrationTest extends AbstractWorkspaceIntegrationTest {

    private static final String SERVER_URL = "https://wiki.example.com";

    @Autowired
    private WebTestClient webTestClient;

    @Autowired
    private ConnectionRepository connectionRepository;

    @Autowired
    private ConnectionHooks connectionHooks;

    @Autowired
    private TransactionTemplate transactions;

    @Autowired
    private CredentialBundleConverter credentialConverter;

    @Autowired
    private OutlineTokenClient outlineApiClient;

    @Autowired
    private OutlineContentClient outlineContentClient;

    @Autowired
    private ConnectionService connectionService;

    @Autowired
    private JdbcTemplate jdbc;

    private Workspace workspace;

    private Connection connection;

    @AfterEach
    void resetOutlineClient() {
        reset(outlineApiClient, outlineContentClient);
    }

    @BeforeEach
    void setUp() {
        reset(outlineApiClient, outlineContentClient);
        User owner = persistUser("outline-conn-owner-" + System.nanoTime());
        workspace = createWorkspace(
                "outline-conn-" + System.nanoTime(),
                "Outline Connection Test",
                "outline-conn-org",
                AccountType.ORG,
                owner);
        connection = seedActiveOutlineConnection(workspace);

        // Admin path: the token probe reports an accepted key without metadata, and the manual
        // reconcile's background pass (real scheduler, mocked client) stays a harmless no-op.
        lenient()
                .when(outlineApiClient.validateToken(SERVER_URL, "outline-token"))
                .thenReturn(new OutlineIdentity("team-1", "Acme", "user-1"));
        lenient()
                .when(outlineApiClient.describeToken(SERVER_URL, "outline-token"))
                .thenReturn(Optional.empty());
        lenient()
                .when(outlineContentClient.listCollections(anyString(), anyString()))
                .thenReturn(List.of());
        lenient()
                .when(outlineContentClient.listDocuments(anyString(), anyString(), anyString()))
                .thenReturn(List.of());
        lenient()
                .when(outlineContentClient.listCollectionDocuments(anyString(), anyString(), anyString()))
                .thenReturn(List.of());
    }

    @Test
    @WithMentorUser
    @DisplayName("a workspace MEMBER cannot reach the token endpoint → 403")
    void nonAdmin_forbidden() {
        User mentor = persistUser("mentor");
        ensureMembership(workspace, mentor, WorkspaceRole.MEMBER);

        tokenRequest().expectStatus().isForbidden().expectBody(Void.class);
    }

    @Test
    @WithAdminUser
    @DisplayName("a workspace ADMIN is admitted: token 200")
    void admin_admitted() {
        ensureAdminMembership(workspace);

        tokenRequest().expectStatus().isOk().expectBody(Void.class);
    }

    @Test
    @WithAdminUser
    void shouldReplaceTheKeyAndKeepTheConnectionWhenAnAdminEntersAKeyOfTheSameTeam() {
        ensureAdminMembership(workspace);
        HookSet held = ConnectionHookFixtures.subscription("subscription-1", "key/route-1");
        ConnectionHookFixtures.store(
                transactions, connectionRepository, connectionHooks, workspace.getId(), connection.getId(), held);
        lenient()
                .when(outlineApiClient.validateToken(SERVER_URL, "outline-new-token"))
                .thenReturn(new OutlineIdentity("team-1", "Acme", "user-1"));

        replaceRequest("outline-new-token").expectStatus().isNoContent().expectBody(Void.class);

        assertThat(connectionService.findActiveBearerToken(workspace.getId(), IntegrationKind.OUTLINE))
                .map(BearerToken::token)
                .contains("outline-new-token");
        Connection stored = connectionRepository.findById(connection.getId()).orElseThrow();
        assertThat(stored.getConfig()).isEqualTo(new OutlineConfig(SERVER_URL));
        assertThat(connectionHooks.find(workspace.getId(), connection.getId())).isEqualTo(held);
        assertThat(jdbc.queryForList(
                        "SELECT new_value::json ->> 'providerKind' FROM config_audit_event"
                                + " WHERE workspace_id = ? AND entity_type = 'WORKSPACE_TOKEN'",
                        String.class,
                        workspace.getId()))
                .containsExactly("OUTLINE");
    }

    @Test
    @WithAdminUser
    void shouldRefuseAKeyOfAnotherOutlineTeamAndKeepTheStoredKey() {
        ensureAdminMembership(workspace);
        lenient()
                .when(outlineApiClient.validateToken(SERVER_URL, "outline-foreign-token"))
                .thenReturn(new OutlineIdentity("team-2", "Other", "user-2"));

        replaceRequest("outline-foreign-token")
                .expectStatus()
                .isEqualTo(HttpStatus.UNPROCESSABLE_CONTENT)
                .expectBody()
                .jsonPath("$.detail")
                .isEqualTo("This key belongs to another Outline team. Use a key of the connected team.");

        assertThat(connectionService.findActiveBearerToken(workspace.getId(), IntegrationKind.OUTLINE))
                .map(BearerToken::token)
                .contains("outline-token");
    }

    @Test
    @WithMentorUser
    void shouldRefuseAMemberWhoTriesToReplaceTheKey() {
        User mentor = persistUser("mentor");
        ensureMembership(workspace, mentor, WorkspaceRole.MEMBER);

        replaceRequest("outline-new-token").expectStatus().isForbidden().expectBody(Void.class);

        assertThat(connectionService.findActiveBearerToken(workspace.getId(), IntegrationKind.OUTLINE))
                .map(BearerToken::token)
                .contains("outline-token");
    }

    @Test
    @WithAdminUser
    void shouldRefuseAnotherTeamWhileTheWorkspaceHoldsAConnection() {
        ensureAdminMembership(workspace);
        acceptTeam("team-2");

        connectRequest("team-2")
                .expectStatus()
                .isEqualTo(HttpStatus.CONFLICT)
                .expectBody()
                .jsonPath("$.detail")
                .isEqualTo(
                        "This workspace already has a connection to Outline. Disconnect it before you connect another one.");

        assertThat(connectionRepository.findByWorkspaceId(workspace.getId()))
                .extracting(Connection::getInstanceKey, Connection::getState)
                .containsExactly(tuple("team-1", IntegrationState.ACTIVE));
    }

    /** The row of a former team is written again, not inserted, so the index answers at a later write. */
    @Test
    @WithAdminUser
    void shouldRefuseAFormerTeamWhileAnotherOneIsConnected() {
        ensureAdminMembership(workspace);
        long former = formerTeam("team-2");
        acceptTeam("team-2");

        connectRequest("team-2")
                .expectStatus()
                .isEqualTo(HttpStatus.CONFLICT)
                .expectBody()
                .jsonPath("$.detail")
                .isEqualTo(
                        "This workspace already has a connection to Outline. Disconnect it before you connect another one.");

        assertThat(connectionRepository.findById(former)).hasValueSatisfying(row -> {
            assertThat(row.getState()).isEqualTo(IntegrationState.UNINSTALLED);
            assertThat(row.hasCredentials()).isFalse();
        });
    }

    @Test
    @WithAdminUser
    void shouldConnectAnotherTeamAfterADisconnect() {
        ensureAdminMembership(workspace);
        disconnect();
        acceptTeam("team-2");

        connectRequest("team-2").expectStatus().isCreated().expectBody(Void.class);

        assertThat(connectionRepository.findByWorkspaceId(workspace.getId()))
                .extracting(Connection::getInstanceKey, Connection::getState)
                .containsExactlyInAnyOrder(
                        tuple("team-1", IntegrationState.UNINSTALLED), tuple("team-2", IntegrationState.ACTIVE));
    }

    /** Without its subscription ID, nothing could remove the webhook that Outline still holds. */
    @Test
    @WithAdminUser
    void shouldKeepTheSubscriptionWhenTheConnectedTeamConnectsAgainAtTheSameAddress() {
        ensureAdminMembership(workspace);
        acceptTeam("team-1");
        HookSet held = ConnectionHookFixtures.subscription("subscription-1", "key/route-1");
        ConnectionHookFixtures.store(
                transactions, connectionRepository, connectionHooks, workspace.getId(), connection.getId(), held);

        connectRequest("team-1").expectStatus().isOk().expectBody(Void.class);

        assertThat(connectionHooks.find(workspace.getId(), connection.getId())).isEqualTo(held);
        assertThat(connectionService.findActiveBearerToken(workspace.getId(), IntegrationKind.OUTLINE))
                .map(BearerToken::token)
                .contains("team-1-key");
    }

    @Test
    @WithAdminUser
    void shouldStoreNoKeyForAnotherAddressWhileTheTeamIsConnected() {
        ensureAdminMembership(workspace);
        HookSet held = ConnectionHookFixtures.subscription("subscription-1", "key/route-1");
        ConnectionHookFixtures.store(
                transactions, connectionRepository, connectionHooks, workspace.getId(), connection.getId(), held);
        String otherServer = "https://other.example.com";
        lenient()
                .when(outlineApiClient.validateToken(otherServer, "other-key"))
                .thenReturn(new OutlineIdentity("team-1", "Acme", "user-1"));

        webTestClient
                .post()
                .uri("/workspaces/{slug}/connections", workspace.getWorkspaceSlug())
                .headers(TestAuthUtils.withCurrentUser())
                .contentType(MediaType.APPLICATION_JSON)
                .bodyValue(Map.of("kind", "OUTLINE", "serverUrl", otherServer, "token", "other-key"))
                .exchange()
                .expectBody(Void.class);

        assertThat(connectionRepository
                        .findById(connection.getId())
                        .orElseThrow()
                        .getConfig())
                .isEqualTo(new OutlineConfig(SERVER_URL));
        assertThat(connectionHooks.find(workspace.getId(), connection.getId())).isEqualTo(held);
        assertThat(connectionService.findActiveBearerToken(workspace.getId(), IntegrationKind.OUTLINE))
                .map(BearerToken::token)
                .contains("outline-token");
    }

    /** Both requests are past the key check before either one writes, so only the database can choose. */
    @Test
    @WithAdminUser
    void shouldConnectOneTeamWhenTwoConnectAtOnce() throws Exception {
        ensureAdminMembership(workspace);
        disconnect();
        var bothChecked = new CyclicBarrier(2);
        for (String team : List.of("team-2", "team-3")) {
            lenient()
                    .when(outlineApiClient.validateToken(SERVER_URL, team + "-key"))
                    .thenAnswer(call -> {
                        bothChecked.await(30, TimeUnit.SECONDS);
                        return new OutlineIdentity(team, "Acme", "user-1");
                    });
        }

        List<HttpStatusCode> answers;
        try (var executor = Executors.newVirtualThreadPerTaskExecutor()) {
            // The request threads have no security context.
            String token = TestAuthUtils.getCurrentUserToken();
            Consumer<HttpHeaders> headers = request -> request.setBearerAuth(token);
            var second = executor.submit(() -> connectStatus("team-2", headers));
            var third = executor.submit(() -> connectStatus("team-3", headers));
            answers = List.of(second.get(60, TimeUnit.SECONDS), third.get(60, TimeUnit.SECONDS));
        }

        assertThat(answers).containsExactlyInAnyOrder(HttpStatus.CREATED, HttpStatus.CONFLICT);
        assertThat(connectionRepository.findByWorkspaceId(workspace.getId()))
                .filteredOn(row -> row.getState() != IntegrationState.UNINSTALLED)
                .singleElement()
                .extracting(Connection::getState)
                .isEqualTo(IntegrationState.ACTIVE);
    }

    @Test
    @WithAdminUser
    void shouldServeTheLiveConnectionWhenTheWorkspaceOnceUsedAnotherTeam() {
        ensureAdminMembership(workspace);
        formerTeam("team-2");

        tokenRequest().expectStatus().isOk().expectBody(Void.class);

        verify(outlineApiClient).validateToken(SERVER_URL, "outline-token");
    }

    // --- helpers ---

    private long formerTeam(String team) {
        var former = new Connection(workspace.getId(), IntegrationKind.OUTLINE, team, new OutlineConfig(SERVER_URL));
        ConnectionFixtures.reachState(former, IntegrationState.ACTIVE);
        ConnectionFixtures.reachState(former, IntegrationState.UNINSTALLED);
        return connectionRepository.saveAndFlush(former).getId();
    }

    private void disconnect() {
        var current = connectionRepository.findById(connection.getId()).orElseThrow();
        ConnectionFixtures.reachState(current, IntegrationState.UNINSTALLED);
        current.setCredentials(null, credentialConverter);
        connectionRepository.saveAndFlush(current);
    }

    private void acceptTeam(String team) {
        lenient()
                .when(outlineApiClient.validateToken(SERVER_URL, team + "-key"))
                .thenReturn(new OutlineIdentity(team, "Acme", "user-1"));
    }

    private WebTestClient.ResponseSpec connectRequest(String team) {
        return connectRequest(team, TestAuthUtils.withCurrentUser());
    }

    private HttpStatusCode connectStatus(String team, Consumer<HttpHeaders> headers) {
        return connectRequest(team, headers)
                .expectBody(Void.class)
                .returnResult()
                .getStatus();
    }

    private WebTestClient.ResponseSpec connectRequest(String team, Consumer<HttpHeaders> headers) {
        return webTestClient
                .post()
                .uri("/workspaces/{slug}/connections", workspace.getWorkspaceSlug())
                .headers(headers)
                .contentType(MediaType.APPLICATION_JSON)
                .bodyValue(Map.of("kind", "OUTLINE", "serverUrl", SERVER_URL, "token", team + "-key"))
                .exchange();
    }

    private WebTestClient.ResponseSpec replaceRequest(String token) {
        return webTestClient
                .put()
                .uri(
                        "/workspaces/{slug}/connections/{connectionId}/token",
                        workspace.getWorkspaceSlug(),
                        connection.getId())
                .headers(TestAuthUtils.withCurrentUser())
                .contentType(MediaType.APPLICATION_JSON)
                .bodyValue(Map.of("token", token))
                .exchange();
    }

    private WebTestClient.ResponseSpec tokenRequest() {
        return webTestClient
                .get()
                .uri("/workspaces/{slug}/connections/outline/token", workspace.getWorkspaceSlug())
                .headers(TestAuthUtils.withCurrentUser())
                .exchange();
    }

    private Connection seedActiveOutlineConnection(Workspace ws) {
        Connection seeded =
                new Connection(ws.getId(), IntegrationKind.OUTLINE, "team-1", new OutlineConfig(SERVER_URL));

        seeded.setCredentials(new BearerToken("outline-token", null), credentialConverter);
        ConnectionFixtures.reachState(seeded, IntegrationState.ACTIVE);
        return connectionRepository.save(seeded);
    }
}
