package de.tum.cit.aet.hephaestus.context.integrations.outline.connections.connection;

import static de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.ConnectedRepositoryFixtures.connectedRepository;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.tuple;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.argThat;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.clearInvocations;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.reset;
import static org.mockito.Mockito.verify;

import de.tum.cit.aet.hephaestus.accounts.identities.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.context.connections.cleanup.ProviderResourceCleanupDispatcher;
import de.tum.cit.aet.hephaestus.context.connections.cleanup.ProviderResourceOperations;
import de.tum.cit.aet.hephaestus.context.connections.connection.Connection;
import de.tum.cit.aet.hephaestus.context.connections.connection.ConnectionDetailDTO;
import de.tum.cit.aet.hephaestus.context.connections.connection.ConnectionFixtures;
import de.tum.cit.aet.hephaestus.context.connections.connection.ConnectionProblemType;
import de.tum.cit.aet.hephaestus.context.connections.connection.ConnectionRepository;
import de.tum.cit.aet.hephaestus.context.connections.connection.ConnectionService;
import de.tum.cit.aet.hephaestus.context.connections.connection.ConnectionState;
import de.tum.cit.aet.hephaestus.context.connections.connection.ConnectionWebhookFixtures;
import de.tum.cit.aet.hephaestus.context.connections.connection.ConnectionWebhooks;
import de.tum.cit.aet.hephaestus.context.connections.connection.ProviderResourceRegistrations;
import de.tum.cit.aet.hephaestus.context.connections.connection.encryption.CredentialBundleConverter;
import de.tum.cit.aet.hephaestus.context.connections.integrations.ConnectionConfig;
import de.tum.cit.aet.hephaestus.context.connections.integrations.CredentialBundle.BearerToken;
import de.tum.cit.aet.hephaestus.context.connections.integrations.ProviderResource;
import de.tum.cit.aet.hephaestus.context.connections.integrations.ProviderResource.ResourceType;
import de.tum.cit.aet.hephaestus.context.connections.integrations.WebhookSet;
import de.tum.cit.aet.hephaestus.context.entities.actors.scm.ProviderUser;
import de.tum.cit.aet.hephaestus.context.entities.items.docs.item.DocumentEvents;
import de.tum.cit.aet.hephaestus.context.integrations.github.connections.connection.GitHubAppConfig;
import de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.repository.ConnectedRepositoryRepository;
import de.tum.cit.aet.hephaestus.context.integrations.gitlab.connections.connection.GitLabConfig;
import de.tum.cit.aet.hephaestus.context.integrations.outline.connections.client.OutlineApiClient;
import de.tum.cit.aet.hephaestus.context.integrations.outline.connections.client.OutlineApiClient.OutlineIdentity;
import de.tum.cit.aet.hephaestus.context.integrations.outline.connections.client.OutlineClientModels;
import de.tum.cit.aet.hephaestus.context.integrations.outline.connections.contract.Outline.Access;
import de.tum.cit.aet.hephaestus.context.integrations.outline.connections.contract.OutlineApiException;
import de.tum.cit.aet.hephaestus.context.integrations.outline.connections.contract.OutlineContent;
import de.tum.cit.aet.hephaestus.context.integrations.outline.connections.contract.OutlineContent.Entries;
import de.tum.cit.aet.hephaestus.context.integrations.outline.connections.contract.OutlineContent.Entry;
import de.tum.cit.aet.hephaestus.context.integrations.outline.connections.contract.OutlineContent.Part;
import de.tum.cit.aet.hephaestus.context.integrations.outline.connections.contract.OutlineContent.Text;
import de.tum.cit.aet.hephaestus.context.integrations.outline.connections.contract.OutlineWebhookClient;
import de.tum.cit.aet.hephaestus.context.integrations.outline.connections.contract.OutlineWebhookClient.Subscription;
import de.tum.cit.aet.hephaestus.context.integrations.outline.connections.credential.OutlineApiKeyClient;
import de.tum.cit.aet.hephaestus.context.integrations.outline.entities.items.domain.OutlineCollection;
import de.tum.cit.aet.hephaestus.context.integrations.outline.entities.items.domain.OutlineCollection.MirrorState;
import de.tum.cit.aet.hephaestus.context.integrations.outline.entities.items.domain.OutlineCollection.SyncStatus;
import de.tum.cit.aet.hephaestus.context.integrations.outline.entities.items.domain.OutlineCollectionRepository;
import de.tum.cit.aet.hephaestus.context.integrations.outline.entities.items.domain.OutlineDocument;
import de.tum.cit.aet.hephaestus.context.integrations.outline.entities.items.domain.OutlineDocumentRepository;
import de.tum.cit.aet.hephaestus.context.integrations.outline.sync.webhooks.ingress.OutlineWebhookSigningSecret;
import de.tum.cit.aet.hephaestus.context.integrations.outline.sync.webhooks.ingress.OutlineWebhookTestFixtures;
import de.tum.cit.aet.hephaestus.context.sync.inbox.InboxMetricNames;
import de.tum.cit.aet.hephaestus.organizations.workspaces.AbstractWorkspaceIntegrationTest;
import de.tum.cit.aet.hephaestus.organizations.workspaces.AccountType;
import de.tum.cit.aet.hephaestus.organizations.workspaces.Membership.WorkspaceRole;
import de.tum.cit.aet.hephaestus.organizations.workspaces.Workspace;
import de.tum.cit.aet.hephaestus.organizations.workspaces.WorkspaceController;
import de.tum.cit.aet.hephaestus.platform.security.PublicApiUrls;
import de.tum.cit.aet.hephaestus.platform.tenancy.OrganizationJobs;
import de.tum.cit.aet.hephaestus.testconfig.ApiWebTestClient;
import de.tum.cit.aet.hephaestus.testconfig.AuditedRequestCheck;
import de.tum.cit.aet.hephaestus.testconfig.FixtureSql;
import de.tum.cit.aet.hephaestus.testconfig.PostgreSQLTestContainer;
import de.tum.cit.aet.hephaestus.testconfig.PublicAddressRows;
import de.tum.cit.aet.hephaestus.testconfig.TestAuthUtils;
import de.tum.cit.aet.hephaestus.testconfig.WithAdminUser;
import de.tum.cit.aet.hephaestus.testconfig.WithMentorUser;
import de.tum.cit.aet.hephaestus.testconfig.WorkFixtures;
import de.tum.cit.aet.hephaestus.testconfig.WorkspaceTestFixtures;
import io.micrometer.core.instrument.MeterRegistry;
import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.time.Duration;
import java.time.Instant;
import java.util.HexFormat;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.CyclicBarrier;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.Consumer;
import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import org.awaitility.Awaitility;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.ApplicationContext;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.HttpStatusCode;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.reactive.server.WebTestClient;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.web.reactive.function.client.WebClientResponseException;
import tools.jackson.databind.json.JsonMapper;

/**
 * Proof for the connections of Outline: the secret-adjacent
 * {@code /connections/{id}/check} and {@code /connections/{id}/token} endpoints (the health snapshot and manual reconcile trigger were
 * absorbed into the unified sync-observability API — see
 * {@code de.tum.cit.aet.hephaestus.integration.core.sync.api.SyncControllerIntegrationTest} for that
 * authorization coverage). The controller is guarded by a class-level
 * {@code @RequireAtLeastWorkspaceAdmin}; this test pins that a workspace MEMBER is refused (403) while a
 * workspace ADMIN is admitted (200), so a future refactor dropping the annotation cannot ship silently.
 * The key replacement is proved here end to end, on the rows it writes; the probe's behaviour lives in
 * {@link OutlineConnectionCheckTest}.
 */
@TestPropertySource(
        properties = {
            "hephaestus.integration.outline.enabled=true",
            "hephaestus.integration.outline.allowed-origins=https://wiki.example.com,https://docs.example.com"
        })
class OutlineConnectionAdminControllerIntegrationTest extends AbstractWorkspaceIntegrationTest {

    private static final String SERVER_URL = "https://wiki.example.com";
    private static final String NEW_SERVER_URL = "https://docs.example.com";
    private static final String COLLECTION = "collection-1";
    private static final String DOCUMENT = "document-1";

    /** A sync first asks Outline which team and account its key has. */
    @MockitoBean(enforceOverride = true)
    private OutlineApiClient transport;

    @Autowired
    private WebTestClient webTestClient;

    @Autowired
    private ConnectionRepository connectionRepository;

    private ConnectionWebhooks connectionWebhooks;

    @Autowired
    private TransactionTemplate transactions;

    @Autowired
    private CredentialBundleConverter credentialConverter;

    @Autowired
    private OutlineApiKeyClient outlineApiClient;

    @Autowired
    private OutlineContent outlineContentClient;

    @Autowired
    private OutlineWebhookClient outlineWebhookClient;

    private ProviderResourceRegistrations registrations;

    private ProviderResourceOperations operations;

    private ProviderResourceCleanupDispatcher removalDispatcher;

    @Autowired
    private PublicApiUrls publicApiUrls;

    @Autowired
    private OutlineCollectionRepository collectionRepository;

    @Autowired
    private OutlineDocumentRepository documentRepository;

    private ConnectionService connectionService;

    /** Each call of this test binds the workspace that it names. */
    @Autowired
    void callers(
            FixtureSql fixtures,
            ConnectionWebhooks connectionWebhooks,
            ProviderResourceRegistrations registrations,
            ProviderResourceOperations operations,
            ConnectionService connectionService,
            ConnectedRepositoryRepository monitors,
            ProviderResourceCleanupDispatcher removalDispatcher) {
        this.connectionWebhooks = fixtures.asWorkspaceCaller(connectionWebhooks);
        this.registrations = fixtures.asWorkspaceCaller(registrations);
        this.operations = fixtures.asWorkspaceCaller(operations);
        this.connectionService = fixtures.asWorkspaceCaller(connectionService);
        this.monitors = fixtures.asWorkspaceCaller(monitors);
        this.removalDispatcher = fixtures.asWorkspaceCaller(removalDispatcher);
    }

    @Autowired
    @FixtureSql.Rows
    private JdbcTemplate jdbc;

    @Autowired
    @FixtureSql.Rows
    private JdbcTemplate fixtureRows;

    private ConnectedRepositoryRepository monitors;

    @Autowired
    private OutlineWebhookSigningSecret routes;

    @Autowired
    private MeterRegistry meters;

    @Autowired
    private ApplicationContext context;

    private Workspace workspace;

    private Connection connection;

    @AfterEach
    void resetOutlineClient() {
        reset(outlineApiClient, outlineContentClient, outlineWebhookClient);
    }

    @BeforeEach
    void setUp() {
        PublicAddressRows.belongTo(jdbc, publicApiUrls);
        reset(outlineApiClient, outlineContentClient, outlineWebhookClient);
        ProviderUser owner = persistUser("outline-conn-owner-" + System.nanoTime());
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
                .when(outlineContentClient.catalog(any(), any(OutlineContent.CatalogMode.class)))
                .thenReturn(new Entries(List.of()));
        lenient()
                .when(outlineContentClient.text(any(), eq(Part.DOCUMENTS), anyString(), any()))
                .thenReturn(new OutlineContent.Listing(List.of()));
        lenient()
                .when(outlineContentClient.text(any(), eq(Part.TREE), anyString(), any()))
                .thenReturn(new Text(JsonMapper.shared().writeValueAsString(List.of())));
    }

    @Test
    @WithMentorUser
    @DisplayName("a workspace MEMBER cannot reach the token endpoint → 403")
    void nonAdmin_forbidden() {
        ProviderUser mentor = persistUser("mentor");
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
        WebhookSet held = holdSubscription("key/route-1");
        lenient()
                .when(outlineApiClient.validateToken(SERVER_URL, "outline-new-token"))
                .thenReturn(new OutlineIdentity("team-1", "Acme", "user-1"));

        assertCredentialRefusal(
                webTestClient
                        .put()
                        .uri(
                                "/workspaces/{slug}/connections/{id}/token",
                                workspace.getWorkspaceSlug(),
                                connection.getId())
                        .bodyValue(Map.of("token", "outline-new-token")),
                Objects.requireNonNull(ensureAdminMembership(workspace).getAccountId()),
                "WORKSPACE_TOKEN_REPLACEMENT");

        replaceRequest("outline-new-token").expectStatus().isNoContent().expectBody(Void.class);

        assertThat(connectionService.findActiveBearerToken(workspace.getId(), IntegrationKind.OUTLINE))
                .map(BearerToken::token)
                .contains("outline-new-token");
        Connection stored = connectionRepository.findById(connection.getId()).orElseThrow();
        assertThat(stored.getConfig()).isEqualTo(new OutlineConfig(SERVER_URL, "team-1"));
        assertThat(connectionWebhooks.find(workspace.getId(), connection.getId()))
                .isEqualTo(held);
        var changes = WorkspaceTestFixtures.readInWorkspace(
                fixtureRows,
                workspace.getId(),
                bound -> bound.queryForList(
                        "SELECT new_value::json ->> 'providerKind' FROM config_audit_event"
                                + " WHERE workspace_id = ? AND entity_type = 'WORKSPACE_TOKEN'",
                        String.class,
                        workspace.getId()));
        assertThat(changes).containsExactly("OUTLINE");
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
                .isEqualTo(
                        "This key belongs to another Outline workspace. Use a key of the connected Outline workspace.");

        assertThat(connectionService.findActiveBearerToken(workspace.getId(), IntegrationKind.OUTLINE))
                .map(BearerToken::token)
                .contains("outline-token");
    }

    /** The replacement and a new connection ask the same check, so a refused key gets the same answer. */
    @ParameterizedTest
    @CsvSource({
        "401, 422, Outline does not accept this key. Check that you copied all of it.",
        "403, 422, Outline refused this key for reading. Give the key read access to the API.",
        "503, 502, Outline did not confirm this key",
    })
    @WithAdminUser
    void shouldAnswerTheSameForANewKeyAndForANewConnection(int outline, int status, String reason) {
        ensureAdminMembership(workspace);
        lenient()
                .when(outlineApiClient.validateToken(SERVER_URL, "refused-key"))
                .thenThrow(new OutlineApiException(
                        "Outline /api/auth.info failed",
                        WebClientResponseException.create(outline, "refused", HttpHeaders.EMPTY, new byte[0], null)));

        replaceRequest("refused-key")
                .expectStatus()
                .isEqualTo(status)
                .expectBody()
                .jsonPath("$.detail")
                .value((String detail) -> assertThat(detail).startsWith(reason));
        disconnectRequest();
        connectRequest("refused")
                .expectStatus()
                .isEqualTo(status)
                .expectBody()
                .jsonPath("$.detail")
                .value((String detail) -> assertThat(detail).startsWith(reason));

        assertThat(connectionRepository
                        .findById(connection.getId())
                        .orElseThrow()
                        .getState())
                .isEqualTo(ConnectionState.DISCONNECTED);
    }

    @Test
    @WithMentorUser
    void shouldRefuseAMemberWhoTriesToReplaceTheKey() {
        ProviderUser mentor = persistUser("mentor");
        ensureMembership(workspace, mentor, WorkspaceRole.MEMBER);

        replaceRequest("outline-new-token").expectStatus().isForbidden().expectBody(Void.class);

        assertThat(connectionService.findActiveBearerToken(workspace.getId(), IntegrationKind.OUTLINE))
                .map(BearerToken::token)
                .contains("outline-token");
    }

    @Test
    @WithAdminUser
    void shouldConnectAnotherTeamBesideTheFirstOne() {
        ensureAdminMembership(workspace);
        acceptTeam("team-2");

        connectRequest("team-2").expectStatus().isCreated().expectBody(Void.class);

        assertThat(connectionRepository.findByWorkspaceId(workspace.getId()))
                .extracting(Connection::getProviderAccountId, Connection::getState)
                .containsExactlyInAnyOrder(
                        tuple("team-1", ConnectionState.ACTIVE), tuple("team-2", ConnectionState.ACTIVE));
        Connection first = connectionRepository.findById(connection.getId()).orElseThrow();
        assertThat(first.getCredentialsGeneration()).isEqualTo(connection.getCredentialsGeneration());
    }

    /** The row of a former team is written again, not inserted. */
    @Test
    @WithAdminUser
    void shouldConnectAFormerTeamAgainBesideTheOtherOne() {
        ensureAdminMembership(workspace);
        long former = formerTeam("team-2");
        acceptTeam("team-2");

        connectRequest("team-2").expectStatus().isOk().expectBody(Void.class);

        assertThat(connectionRepository.findByWorkspaceId(workspace.getId()))
                .extracting(Connection::getId, Connection::getState)
                .containsExactlyInAnyOrder(
                        tuple(connection.getId(), ConnectionState.ACTIVE), tuple(former, ConnectionState.ACTIVE));
    }

    @Test
    @WithAdminUser
    void shouldConnectAnotherTeamAfterADisconnect() {
        ensureAdminMembership(workspace);
        disconnect();
        acceptTeam("team-2");

        assertCredentialRefusal(
                webTestClient
                        .post()
                        .uri("/workspaces/{slug}/connections", workspace.getWorkspaceSlug())
                        .bodyValue(Map.of("kind", "OUTLINE", "serverUrl", SERVER_URL, "apiKey", "team-2-key")),
                Objects.requireNonNull(ensureAdminMembership(workspace).getAccountId()),
                "WORKSPACE_TOKEN_CONNECTION");

        connectRequest("team-2").expectStatus().isCreated().expectBody(Void.class);

        assertThat(connectionRepository.findByWorkspaceId(workspace.getId()))
                .extracting(Connection::getProviderAccountId, Connection::getState)
                .containsExactlyInAnyOrder(
                        tuple("team-1", ConnectionState.DISCONNECTED), tuple("team-2", ConnectionState.ACTIVE));
    }

    /** Without its subscription ID, nothing could remove the webhook that Outline still holds. */
    @Test
    @WithAdminUser
    void shouldKeepTheSubscriptionWhenTheConnectedTeamConnectsAgainAtTheSameAddress() {
        ensureAdminMembership(workspace);
        acceptTeam("team-1");
        WebhookSet held = holdSubscription("key/route-1");

        connectRequest("team-1").expectStatus().isOk().expectBody(Void.class);

        assertThat(connectionWebhooks.find(workspace.getId(), connection.getId()))
                .isEqualTo(held);
        assertThat(connectionService.findActiveBearerToken(workspace.getId(), IntegrationKind.OUTLINE))
                .map(BearerToken::token)
                .contains("team-1-key");
    }

    @Test
    @WithAdminUser
    void shouldStoreNoKeyForAnotherAddressWhileTheTeamIsConnected() {
        ensureAdminMembership(workspace);
        WebhookSet held = holdSubscription("key/route-1");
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
                .isEqualTo(new OutlineConfig(SERVER_URL, "team-1"));
        assertThat(connectionWebhooks.find(workspace.getId(), connection.getId()))
                .isEqualTo(held);
        assertThat(connectionService.findActiveBearerToken(workspace.getId(), IntegrationKind.OUTLINE))
                .map(BearerToken::token)
                .contains("outline-token");
    }

    /** A team keeps its ID, its collections and its documents when its server moves, so only the address tells them apart. */
    @Test
    @WithAdminUser
    void shouldMirrorOnlyTheNewAddressWhenTheSameTeamConnectsThereAfterADisconnect() {
        ensureAdminMembership(workspace);
        mirrorOldDocument();
        disconnectRequest();
        assertThat(documentOf(connection.getId())).isEmpty();
        acceptTeam(NEW_SERVER_URL, "team-1");
        serveNewDocument();
        OutlineWebhookTestFixtures.acceptsSubscriptions(outlineWebhookClient);
        clearInvocations(outlineApiClient, outlineContentClient);

        connectRequest(NEW_SERVER_URL, "team-1", TestAuthUtils.withCurrentUser())
                .expectStatus()
                .isOk()
                .expectBody(Void.class);
        registerCollection();

        Awaitility.await()
                .atMost(Duration.ofSeconds(30))
                .untilAsserted(() -> assertThat(documentOf(connection.getId()))
                        .map(OutlineDocument::getBodyMarkdown)
                        .contains("# New address"));
        assertThat(connectionRepository.findByWorkspaceId(workspace.getId()))
                .singleElement()
                .satisfies(row -> {
                    assertThat(row.getId()).isEqualTo(connection.getId());
                    assertThat(row.getState()).isEqualTo(ConnectionState.ACTIVE);
                    assertThat(row.getOrigin()).isEqualTo(NEW_SERVER_URL);
                    assertThat(row.getConfig())
                            .isInstanceOfSatisfying(
                                    OutlineConfig.class,
                                    config -> assertThat(config.serverUrl()).isEqualTo(NEW_SERVER_URL));
                });
        assertThat(connectionService.findActiveBearerToken(workspace.getId(), IntegrationKind.OUTLINE))
                .map(BearerToken::token)
                .contains("team-1-key");
        // Neither address sees the key of the other one, and no read goes to the old address.
        verify(outlineContentClient, never()).catalog(at(SERVER_URL), any(OutlineContent.CatalogMode.class));
        verify(outlineWebhookClient, never()).listWebhookSubscriptions(SERVER_URL, "team-1-key");
        verify(outlineWebhookClient, never()).listWebhookSubscriptions(NEW_SERVER_URL, "outline-token");
        assertThat(fixtureRows.queryForList(
                        "SELECT event_type FROM connection_audit WHERE workspace_id = ? AND connection_id = ? ORDER BY"
                                + " id",
                        String.class,
                        workspace.getId(),
                        connection.getId()))
                .containsSubsequence("DISCONNECT", "DATA_ERASED", "INITIATE");
    }

    /** Outline answers the creation after the disconnect, so the subscription exists only at the old address. */
    @Test
    @WithAdminUser
    void shouldRemoveALateSubscriptionAtTheOldAddressBeforeTheTeamConnectsAtTheNewOne() {
        ensureAdminMembership(workspace);
        acceptTeam(NEW_SERVER_URL, "team-1");
        String url = publicApiUrls
                .originUri("/webhooks/outline/{keyId}/{routeId}", "key-1", "late-route")
                .toString();
        String ownership = ProviderResource.fingerprint(url);
        UUID registration = registrations.beginRegistration(
                workspace.getId(),
                connection.getId(),
                connection.getLifecycleGeneration(),
                connection.getCredentialsGeneration(),
                WebhookSet.NONE,
                new ProviderResource(
                        IntegrationKind.OUTLINE,
                        SERVER_URL,
                        ResourceType.REGISTRATION,
                        "",
                        UUID.randomUUID().toString(),
                        ownership));
        disconnectRequest();

        connectRequest(NEW_SERVER_URL, "team-1", TestAuthUtils.withCurrentUser())
                .expectStatus()
                .isEqualTo(HttpStatus.CONFLICT)
                .expectBody()
                .jsonPath("$.detail")
                .isEqualTo("Hephaestus is still removing its webhook from the previous Outline address. "
                        + "This can take up to an hour. Then connect again.");

        lenient()
                .when(outlineWebhookClient.listWebhookSubscriptions(SERVER_URL, "outline-token"))
                .thenReturn(List.of(new Subscription("late-subscription", "Hephaestus", url, true)));
        lenient()
                .when(outlineWebhookClient.deleteWebhookSubscription(SERVER_URL, "outline-token", "late-subscription"))
                .thenReturn(true);
        boolean adopted = registrations.completeRegistration(
                workspace.getId(),
                connection.getId(),
                registration,
                new ProviderResource(
                        IntegrationKind.OUTLINE,
                        SERVER_URL,
                        ResourceType.SUBSCRIPTION,
                        "",
                        "late-subscription",
                        ownership),
                hooks -> ConnectionWebhookFixtures.subscription(
                        UUID.randomUUID(),
                        new WebhookSet.Hook(UUID.randomUUID(), null, "late-subscription", ownership),
                        "key-1/late-route"));

        assertThat(adopted).isFalse();
        verify(outlineWebhookClient).deleteWebhookSubscription(SERVER_URL, "outline-token", "late-subscription");
        assertThat(operations.progressOf(workspace.getId(), connection.getId())).isEmpty();
        connectRequest(NEW_SERVER_URL, "team-1", TestAuthUtils.withCurrentUser())
                .expectStatus()
                .isOk()
                .expectBody(Void.class);
        verify(outlineWebhookClient, never()).deleteWebhookSubscription(eq(NEW_SERVER_URL), anyString(), anyString());
    }

    @Test
    @WithAdminUser
    void shouldRefuseTheNewAddressWhileTheRemovalAtTheOldOneRuns() {
        ensureAdminMembership(workspace);
        holdSubscription("key/route-1");
        acceptTeam(NEW_SERVER_URL, "team-1");
        String token = TestAuthUtils.getCurrentUserToken();
        var duringRemoval = new AtomicReference<String>();
        lenient()
                .when(outlineWebhookClient.listWebhookSubscriptions(SERVER_URL, "outline-token"))
                .thenAnswer(call -> {
                    duringRemoval.set(Objects.requireNonNull(
                            connectRequest(NEW_SERVER_URL, "team-1", request -> request.setBearerAuth(token))
                                    .expectStatus()
                                    .isEqualTo(HttpStatus.CONFLICT)
                                    .expectBody(String.class)
                                    .returnResult()
                                    .getResponseBody()));
                    return List.of();
                });

        disconnectRequest();

        // The erasure is due too at this moment, so only the text tells which rule refused.
        assertThat(duringRemoval.get()).contains("still removing its webhook from the previous Outline address");
        connectRequest(NEW_SERVER_URL, "team-1", TestAuthUtils.withCurrentUser())
                .expectStatus()
                .isOk()
                .expectBody(Void.class);
    }

    @Test
    @WithAdminUser
    void shouldNameTheUnconfirmedAddressWhenItKeepsTheRemovalAtTheOldAddressWaiting() {
        ensureAdminMembership(workspace);
        holdSubscription("key/route-1");
        acceptTeam(NEW_SERVER_URL, "team-1");
        PublicAddressRows.store(jdbc, "https://old.example.org");
        disconnectRequest();

        connectRequest(NEW_SERVER_URL, "team-1", TestAuthUtils.withCurrentUser())
                .expectStatus()
                .isEqualTo(HttpStatus.CONFLICT)
                .expectBody()
                .jsonPath("$.type")
                .value(String.class, type -> assertThat(type).endsWith("public-address-not-confirmed"));

        PublicAddressRows.belongTo(jdbc, publicApiUrls);
        retryRemovalsAtTheOldAddress();
        connectRequest(NEW_SERVER_URL, "team-1", TestAuthUtils.withCurrentUser())
                .expectStatus()
                .isOk()
                .expectBody(Void.class);
    }

    /** The old server is often gone after a move, so a removal that failed must not hold the team back. */
    @Test
    @WithAdminUser
    void shouldKeepTheRemovalOpenAndNeverSendANewKeyToTheOldAddressWhenTheOldServerDoesNotAnswer() {
        ensureAdminMembership(workspace);
        holdSubscription("key/route-1");
        acceptTeam(NEW_SERVER_URL, "team-1");
        OutlineWebhookTestFixtures.acceptsSubscriptions(outlineWebhookClient);
        lenient()
                .when(outlineWebhookClient.listWebhookSubscriptions(SERVER_URL, "outline-token"))
                .thenThrow(new OutlineApiException("unreachable"));
        disconnectRequest();

        connectRequest(NEW_SERVER_URL, "team-1", TestAuthUtils.withCurrentUser())
                .expectStatus()
                .isOk()
                .expectBody(Void.class);

        assertThat(removalsAtTheOldAddress()).containsExactly("subscription-1 AWAITING_CONFIRMATION");
        retryRemovalsAtTheOldAddress();
        // No key of this connection works there any more, so an admin must confirm the removal.
        assertThat(removalsAtTheOldAddress()).containsExactly("subscription-1 NEEDS_AUTHORIZATION");

        lenient()
                .when(outlineApiClient.validateToken(NEW_SERVER_URL, "outline-new-token"))
                .thenReturn(new OutlineIdentity("team-1", "Acme", "user-1"));
        replaceRequest("outline-new-token").expectStatus().isNoContent().expectBody(Void.class);
        retryRemovalsAtTheOldAddress();

        assertThat(removalsAtTheOldAddress()).containsExactly("subscription-1 NEEDS_AUTHORIZATION");
        for (String newKey : List.of("team-1-key", "outline-new-token")) {
            verify(outlineWebhookClient, never()).listWebhookSubscriptions(SERVER_URL, newKey);
            verify(outlineWebhookClient, never()).deleteWebhookSubscription(eq(SERVER_URL), eq(newKey), anyString());
        }
    }

    /** The address is the same, so the new key belongs to the server that still holds the webhook. */
    @Test
    @WithAdminUser
    void shouldFinishAnOpenRemovalWithTheReplacedKeyWhenTheAddressIsTheSame() {
        ensureAdminMembership(workspace);
        String url = publicApiUrls
                .originUri("/webhooks/outline/{keyId}/{routeId}", "key-1", "old-route")
                .toString();
        holdSubscription("key-1/old-route");
        OutlineWebhookTestFixtures.acceptsSubscriptions(outlineWebhookClient);
        lenient()
                .when(outlineWebhookClient.listWebhookSubscriptions(SERVER_URL, "outline-token"))
                .thenThrow(new OutlineApiException("no answer"));
        disconnectRequest();
        acceptTeam("team-1");
        connectRequest("team-1").expectStatus().isOk().expectBody(Void.class);
        lenient()
                .when(outlineApiClient.validateToken(SERVER_URL, "outline-new-token"))
                .thenReturn(new OutlineIdentity("team-1", "Acme", "user-1"));
        replaceRequest("outline-new-token").expectStatus().isNoContent().expectBody(Void.class);
        assertThat(removalsAtTheOldAddress()).containsExactly("subscription-1 AWAITING_CONFIRMATION");
        lenient()
                .when(outlineWebhookClient.listWebhookSubscriptions(SERVER_URL, "outline-new-token"))
                .thenReturn(List.of(new Subscription("subscription-1", "Hephaestus", url, true)));
        lenient()
                .when(outlineWebhookClient.deleteWebhookSubscription(SERVER_URL, "outline-new-token", "subscription-1"))
                .thenReturn(true);

        retryRemovalsAtTheOldAddress();

        verify(outlineWebhookClient).deleteWebhookSubscription(SERVER_URL, "outline-new-token", "subscription-1");
        assertThat(removalsAtTheOldAddress()).isEmpty();
    }

    @Test
    @WithAdminUser
    void shouldRefuseANewAddressOfTheSameTeamWhileItIsConnected() {
        ensureAdminMembership(workspace);
        acceptTeam(NEW_SERVER_URL, "team-1");

        connectRequest(NEW_SERVER_URL, "team-1", TestAuthUtils.withCurrentUser())
                .expectStatus()
                .isEqualTo(HttpStatus.CONFLICT)
                .expectBody()
                .jsonPath("$.detail")
                .isEqualTo("This Outline workspace is already connected at " + SERVER_URL
                        + ". A second connection would show its work twice. If Outline moved to the new"
                        + " address, disconnect that connection first, then connect again.");

        Connection stored = connectionRepository.findById(connection.getId()).orElseThrow();
        assertThat(stored.getState()).isEqualTo(ConnectionState.ACTIVE);
        assertThat(stored.getConfig()).isEqualTo(new OutlineConfig(SERVER_URL, "team-1"));
        assertThat(stored.getCredentialsGeneration()).isEqualTo(connection.getCredentialsGeneration());
    }

    /** Both requests are past the key check before either one writes, so the lock of the workspace chooses. */
    @Test
    @WithAdminUser
    void shouldConnectATeamOnceWhenTwoAddressesOfItConnectAtOnce() throws Exception {
        ensureAdminMembership(workspace);
        disconnect();
        var bothChecked = new CyclicBarrier(2);
        List.of(SERVER_URL, NEW_SERVER_URL)
                .forEach(serverUrl -> lenient()
                        .when(outlineApiClient.validateToken(serverUrl, "team-2-key"))
                        .thenAnswer(call -> {
                            bothChecked.await(30, TimeUnit.SECONDS);
                            return new OutlineIdentity("team-2", "Acme", "user-1");
                        }));

        List<HttpStatusCode> answers;
        try (var executor = Executors.newVirtualThreadPerTaskExecutor()) {
            // The request threads have no security context.
            String token = TestAuthUtils.getCurrentUserToken();
            Consumer<HttpHeaders> headers = request -> request.setBearerAuth(token);
            var first =
                    executor.submit(OrganizationJobs.captureCall(() -> connectStatus(SERVER_URL, "team-2", headers)));
            var second = executor.submit(
                    OrganizationJobs.captureCall(() -> connectStatus(NEW_SERVER_URL, "team-2", headers)));
            answers = List.of(first.get(60, TimeUnit.SECONDS), second.get(60, TimeUnit.SECONDS));
        }

        assertThat(answers).containsExactlyInAnyOrder(HttpStatus.CREATED, HttpStatus.CONFLICT);
        assertThat(connectionRepository.findByWorkspaceId(workspace.getId()))
                .filteredOn(row -> row.getState() != ConnectionState.DISCONNECTED)
                .singleElement()
                .extracting(Connection::getState)
                .isEqualTo(ConnectionState.ACTIVE);
    }

    @Test
    @WithAdminUser
    void shouldServeTheLiveConnectionWhenTheWorkspaceOnceUsedAnotherTeam() {
        ensureAdminMembership(workspace);
        formerTeam("team-2");

        tokenRequest().expectStatus().isOk().expectBody(Void.class);

        verify(outlineApiClient).validateToken(SERVER_URL, "outline-token");
    }

    @Test
    @WithAdminUser
    void shouldSendNoKeyForAConnectionThatThisReadDoesNotServe() {
        ensureAdminMembership(workspace);
        Workspace other = createWorkspace("other-team", "Other", "other-team", AccountType.ORG, persistUser("other"));
        Connection foreign = seedActiveOutlineConnection(other);
        tokenRequest(foreign.getId()).expectStatus().isNotFound().expectBody(Void.class);
        disconnect();
        tokenRequest().expectStatus().isNotFound().expectBody(Void.class);

        verify(outlineApiClient, never()).validateToken(anyString(), anyString());
    }

    /** The removal at Outline is still open, so the old subscription goes on sending. */
    @Test
    @WithAdminUser
    void shouldStoreOnlyDeliveriesOfTheNewSubscriptionAfterTheTeamConnectsAgain() throws GeneralSecurityException {
        ensureAdminMembership(workspace);
        String oldRoute = routes.issue().route();
        holdSubscription(oldRoute);
        lenient()
                .when(outlineWebhookClient.listWebhookSubscriptions(SERVER_URL, "outline-token"))
                .thenThrow(new OutlineApiException("no answer"));
        disconnectRequest();
        acceptTeam("team-1");
        double refused = deliveriesWithoutSubscription();
        var whileRegistering = new AtomicReference<HttpStatusCode>();
        doAnswer(call -> {
                    // The connection is active again and holds no subscription yet.
                    whileRegistering.set(deliver("subscription-1", oldRoute, "old-1"));
                    return "subscription-2";
                })
                .when(outlineWebhookClient)
                .createWebhookSubscription(anyString(), anyString(), anyString(), anyString(), anyString(), anyList());

        // Tests run the listener of the new connection in the request, so it has its subscription after the answer.
        connectRequest("team-1").expectStatus().isOk().expectBody(Void.class);
        assertThat(ConnectionWebhookFixtures.nativeIds(connectionWebhooks.find(workspace.getId(), connection.getId())))
                .containsExactly("subscription-2");
        String newRoute = Objects.requireNonNull(
                connectionWebhooks.find(workspace.getId(), connection.getId()).route());

        assertThat(whileRegistering.get()).isEqualTo(HttpStatus.ACCEPTED);
        assertThat(deliver("subscription-1", oldRoute, "old-2")).isEqualTo(HttpStatus.ACCEPTED);
        assertThat(deliveriesWithoutSubscription()).isEqualTo(refused + 2);
        assertThat(storedEvents()).isEmpty();

        assertThat(deliver("subscription-2", newRoute, "new-1")).isEqualTo(HttpStatus.ACCEPTED);
        assertThat(storedEvents()).containsExactly("new-1");
    }

    /** A suspended workspace hides its connections and keeps their data, so an admin resumes it before a disconnect. */
    @ParameterizedTest
    @ValueSource(strings = {"GITHUB", "GITLAB", "OUTLINE"})
    @WithAdminUser
    void shouldRefuseADisconnectUntilTheSuspendedWorkspaceIsResumed(IntegrationKind disconnected) {
        ensureAdminMembership(workspace);
        mirrorOldDocument();
        IntegrationKind sourceKind =
                IntegrationKind.GITLAB.equals(disconnected) ? IntegrationKind.GITLAB : IntegrationKind.GITHUB;
        Connection source = seedSourceConnection(workspace, sourceKind);
        monitorRepository(workspace, source);
        Workspace neighbour = createWorkspace(
                "outline-neighbour-" + System.nanoTime(),
                "Neighbour",
                "outline-neighbour-org",
                AccountType.ORG,
                persistUser("outline-neighbour-owner-" + System.nanoTime()));
        mirrorDocument(seedActiveOutlineConnection(neighbour, NEW_SERVER_URL, "team-2"));
        monitorRepository(neighbour, seedSourceConnection(neighbour, sourceKind));
        Connection target = IntegrationKind.OUTLINE.equals(disconnected) ? connection : source;
        String etag = etag(target);
        changeStatus("SUSPENDED");

        disconnectRequest(target, etag).expectStatus().isNotFound().expectBody(Void.class);

        assertThat(connectionRepository.findById(target.getId())).hasValueSatisfying(kept -> {
            assertThat(kept.getState()).isEqualTo(ConnectionState.ACTIVE);
            assertThat(kept.getCredentialsEncrypted()).isEqualTo(target.getCredentialsEncrypted());
            assertThat(kept.getEraseAfter()).isNull();
        });
        assertThat(documentsOf(workspace)).isOne();
        assertThat(monitors.findByWorkspaceId(workspace.getId())).hasSize(1);

        changeStatus("ACTIVE");
        disconnectRequest(target, etag).expectStatus().isNoContent().expectBody(Void.class);

        assertThat(connectionRepository.findById(target.getId()))
                .get()
                .extracting(Connection::getState)
                .isEqualTo(ConnectionState.DISCONNECTED);
        boolean outline = IntegrationKind.OUTLINE.equals(disconnected);
        assertThat(documentsOf(workspace)).isEqualTo(outline ? 0 : 1);
        assertThat(monitors.findByWorkspaceId(workspace.getId())).hasSize(outline ? 1 : 0);
        assertThat(documentsOf(neighbour)).isOne();
        assertThat(monitors.findByWorkspaceId(neighbour.getId())).hasSize(1);
        assertThat(connectionRepository.findByWorkspaceId(neighbour.getId()))
                .extracting(Connection::getState)
                .containsExactly(ConnectionState.ACTIVE, ConnectionState.ACTIVE);
    }

    @Test
    @WithAdminUser
    void shouldDeleteTheWorkspaceAndItsDataWhileGitHubSuspendsTheApp() {
        ensureOwnerMembership(workspace);
        mirrorOldDocument();
        var github = seedSourceConnection(workspace, IntegrationKind.GITHUB);
        ConnectionFixtures.report(github, ConnectionProblemType.PROVIDER_SUSPENDED, Instant.now());
        connectionRepository.saveAndFlush(github);

        webTestClient
                .delete()
                .uri("/workspaces/{slug}", workspace.getWorkspaceSlug())
                .headers(TestAuthUtils.withCurrentUser())
                .exchange()
                .expectStatus()
                .isNoContent()
                .expectBody(Void.class);
        // One row names the request of the owner, and one the end of the deletion.
        AuditedRequestCheck.acceptBulk(WorkspaceController.class, "purgeWorkspace", 2);

        assertThat(fixtureRows.queryForObject(
                        "SELECT status FROM workspace WHERE id = ?", String.class, workspace.getId()))
                .isEqualTo("PURGED");
        assertThat(documentsOf(workspace)).isZero();
        assertThat(connectionRepository.findByWorkspaceId(workspace.getId())).noneMatch(Connection::hasCredentials);
    }

    // --- helpers ---

    /** Sends an event as the subscription does that posts to {@code route}. */
    private HttpStatusCode deliver(String subscription, String route, String eventId) throws GeneralSecurityException {
        String[] segments = route.split("/", 2);
        String body = """
            {"id":"%s","webhookSubscriptionId":"%s","event":"documents.update","payload":{"id":"document-1"}}
            """.formatted(eventId, subscription);
        String time = Long.toString(Instant.now().toEpochMilli());
        Mac mac = Mac.getInstance("HmacSHA256");
        mac.init(
                new SecretKeySpec(routes.signingSecret(segments[0], segments[1]).orElseThrow(), "HmacSHA256"));
        String signature = HexFormat.of().formatHex(mac.doFinal((time + "." + body).getBytes(StandardCharsets.UTF_8)));
        return webTestClient
                .post()
                .uri(ApiWebTestClient.root(context, "/webhooks/outline/" + route))
                .header("Outline-Signature", "t=" + time + ",s=" + signature)
                .contentType(MediaType.APPLICATION_JSON)
                .bodyValue(body.getBytes(StandardCharsets.UTF_8))
                .exchange()
                .expectBody(Void.class)
                .returnResult()
                .getStatus();
    }

    private double deliveriesWithoutSubscription() {
        return meters.counter(InboxMetricNames.WEBHOOK_REJECTED, "provider", "outline", "reason", "no-subscription")
                .count();
    }

    private List<String> storedEvents() {
        return fixtureRows
                .queryForList(
                        "SELECT convert_from(payload, 'UTF8')::jsonb ->> 'id' FROM provider_event WHERE workspace_id ="
                                + " ?",
                        String.class,
                        workspace.getId())
                .stream()
                .map(Objects::requireNonNull)
                .toList();
    }

    private Connection seedSourceConnection(Workspace owner, IntegrationKind kind) {
        ConnectionConfig config = IntegrationKind.GITLAB.equals(kind)
                ? new GitLabConfig("https://gitlab.example.test", 42L, null)
                : new GitHubAppConfig(System.nanoTime(), "https://github.com");
        var source = new Connection(owner.getId(), kind, config);
        source.setCredentials(new BearerToken("source-token-" + owner.getId(), null), credentialConverter);
        ConnectionFixtures.reachState(source, ConnectionState.ACTIVE);
        return connectionRepository.saveAndFlush(source);
    }

    private void monitorRepository(Workspace owner, Connection source) {
        monitors.saveAndFlush(
                connectedRepository(owner, source.getId(), owner.getAccountLogin() + "/app", System.nanoTime()));
    }

    private long documentsOf(Workspace owner) {
        return Objects.requireNonNull(PostgreSQLTestContainer.ownerJdbc()
                .queryForObject(
                        "SELECT count(*) FROM outline.document WHERE workspace_id = ?", Long.class, owner.getId()));
    }

    private void changeStatus(String status) {
        statusRequest(status).expectStatus().isOk().expectBody(Void.class);
    }

    private WebTestClient.ResponseSpec statusRequest(String status) {
        return webTestClient
                .patch()
                .uri("/workspaces/{slug}/status", workspace.getWorkspaceSlug())
                .headers(TestAuthUtils.withCurrentUser())
                .contentType(MediaType.APPLICATION_JSON)
                .bodyValue(Map.of("status", status))
                .exchange();
    }

    /** The connection holds the webhook {@code subscription-1}, which posts to {@code route}. */
    private WebhookSet holdSubscription(String route) {
        WebhookSet held = ConnectionWebhookFixtures.subscription("subscription-1", route);
        ConnectionWebhookFixtures.store(
                transactions, connectionRepository, connectionWebhooks, workspace.getId(), connection.getId(), held);
        return held;
    }

    private List<String> removalsAtTheOldAddress() {
        return fixtureRows.queryForList("""
            SELECT operation.resource_id || ' ' || operation.state
            FROM provider_resource_operation operation
            JOIN provider_resource_operation_owner reference ON reference.operation_id = operation.id
            WHERE reference.connection_id = ? AND operation.origin = ? AND operation.resource_type = 'SUBSCRIPTION'
            """, String.class, connection.getId(), SERVER_URL).stream()
                .map(Objects::requireNonNull)
                .toList();
    }

    /** Does what the scheduled retry does, without the wait. */
    private void retryRemovalsAtTheOldAddress() {
        fixtureRows.update("""
            UPDATE provider_resource_operation operation SET next_attempt_at = clock_timestamp() - interval '1 minute'
            FROM provider_resource_operation_owner reference
            WHERE reference.operation_id = operation.id AND reference.connection_id = ? AND operation.origin = ?
              AND operation.resource_type = 'SUBSCRIPTION'
            """, connection.getId(), SERVER_URL);
        removalDispatcher.removeNow(
                connection.getWorkspaceId(), Objects.requireNonNull(connection.getId()), Instant.MAX);
    }

    private long formerTeam(String team) {
        var former = ConnectionFixtures.outline(workspace.getId(), SERVER_URL, team);
        ConnectionFixtures.reachState(former, ConnectionState.ACTIVE);
        ConnectionFixtures.reachState(former, ConnectionState.DISCONNECTED);
        return connectionRepository.saveAndFlush(former).getId();
    }

    private void disconnect() {
        var current = connectionRepository.findById(connection.getId()).orElseThrow();
        ConnectionFixtures.reachState(current, ConnectionState.DISCONNECTED);
        current.setCredentials(null, credentialConverter);
        connectionRepository.saveAndFlush(current);
    }

    private void mirrorOldDocument() {
        mirrorDocument(connection);
    }

    private void mirrorDocument(Connection owner) {
        var collection = new OutlineCollection();
        collection.setWorkspaceId(owner.getWorkspaceId());
        collection.setConnectionId(owner.getId());
        collection.setCollectionId(COLLECTION);
        collection.setState(MirrorState.ENABLED);
        collection.setSyncStatus(SyncStatus.COMPLETE);
        databaseTestUtils.saveInWorkspace(owner.getWorkspaceId(), collectionRepository, collection);
        var document = new OutlineDocument();
        document.setWorkspaceId(owner.getWorkspaceId());
        document.setConnectionId(owner.getId());
        document.setCollectionId(COLLECTION);
        document.setDocumentId(DOCUMENT);
        document.setItemId(WorkFixtures.supply(
                        document.getWorkspaceId(),
                        document.getConnectionId(),
                        DocumentEvents.DOCUMENT,
                        document.getDocumentId(),
                        null)
                .itemId());
        document.setTitle("Old");
        document.setBodyMarkdown("# Old address");
        databaseTestUtils.saveInWorkspace(owner.getWorkspaceId(), documentRepository, document);
    }

    /** The client reads the key of the grant itself, so the address tells the connections apart. */
    private static Access at(String serverUrl) {
        return argThat(grant -> grant != null && serverUrl.equals(grant.serverUrl()));
    }

    private void serveNewDocument() {
        Instant changed = Instant.parse("2026-02-01T00:00:00Z");
        var author = OutlineClientModels.user("user-1", "Ada Lovelace");
        lenient()
                .when(transport.validateToken(eq(NEW_SERVER_URL), anyString()))
                .thenReturn(new OutlineIdentity("team-1", "Acme", "user-1"));
        lenient()
                .when(outlineContentClient.catalog(at(NEW_SERVER_URL), any(OutlineContent.CatalogMode.class)))
                .thenReturn(new Entries(List.of(
                        new Entry(COLLECTION, NEW_SERVER_URL, "Design", "col1", null, null, null, null, null, null))));
        lenient()
                .when(outlineContentClient.text(at(NEW_SERVER_URL), eq(Part.TREE), eq(COLLECTION), any()))
                .thenReturn(new Text(JsonMapper.shared()
                        .writeValueAsString(
                                List.of(OutlineClientModels.node(DOCUMENT, "New", "/doc/" + DOCUMENT, List.of())))));
        lenient()
                .when(outlineContentClient.text(at(NEW_SERVER_URL), eq(Part.DOCUMENTS), eq(COLLECTION), any()))
                .thenReturn(OutlineClientModels.listing(List.of(OutlineClientModels.document(
                        DOCUMENT,
                        "/doc/" + DOCUMENT,
                        "New",
                        changed,
                        changed,
                        DOCUMENT,
                        null,
                        COLLECTION,
                        author,
                        author,
                        List.of("user-1"),
                        null))));
        lenient()
                .when(outlineContentClient.text(at(NEW_SERVER_URL), eq(Part.MARKDOWN), eq(DOCUMENT), any()))
                .thenReturn(new Text("# New address"));
    }

    private void registerCollection() {
        webTestClient
                .post()
                .uri(
                        "/workspaces/{slug}/connections/{id}/collections",
                        workspace.getWorkspaceSlug(),
                        connection.getId())
                .headers(TestAuthUtils.withCurrentUser())
                .contentType(MediaType.APPLICATION_JSON)
                .bodyValue(Map.of("collections", List.of(Map.of("nativeId", COLLECTION))))
                .exchange()
                .expectStatus()
                .isOk()
                .expectBody()
                .jsonPath("$.results[0].collection.nativeId")
                .isEqualTo(COLLECTION);
    }

    /** The removal at a provider and the erasure both run before the answer. */
    private void disconnectRequest() {
        disconnectRequest(connection, etag(connection))
                .expectStatus()
                .isNoContent()
                .expectBody(Void.class);
    }

    private String etag(Connection target) {
        var read = webTestClient
                .get()
                .uri("/workspaces/{slug}/connections/{id}", workspace.getWorkspaceSlug(), target.getId())
                .headers(TestAuthUtils.withCurrentUser())
                .exchange()
                .expectStatus()
                .isOk()
                .expectBody(ConnectionDetailDTO.class)
                .returnResult();
        return Objects.requireNonNull(read.getResponseBody()).etag();
    }

    private WebTestClient.ResponseSpec disconnectRequest(Connection target, String etag) {
        return webTestClient
                .delete()
                .uri("/workspaces/{slug}/connections/{id}", workspace.getWorkspaceSlug(), target.getId())
                .headers(TestAuthUtils.withCurrentUser())
                .header(HttpHeaders.IF_MATCH, etag)
                .exchange();
    }

    private void acceptTeam(String team) {
        acceptTeam(SERVER_URL, team);
    }

    private void acceptTeam(String serverUrl, String team) {
        lenient()
                .when(outlineApiClient.validateToken(serverUrl, team + "-key"))
                .thenReturn(new OutlineIdentity(team, "Acme", "user-1"));
    }

    private WebTestClient.ResponseSpec connectRequest(String team) {
        return connectRequest(SERVER_URL, team, TestAuthUtils.withCurrentUser());
    }

    private HttpStatusCode connectStatus(String serverUrl, String team, Consumer<HttpHeaders> headers) {
        return connectRequest(serverUrl, team, headers)
                .expectBody(Void.class)
                .returnResult()
                .getStatus();
    }

    private WebTestClient.ResponseSpec connectRequest(String serverUrl, String team, Consumer<HttpHeaders> headers) {
        return webTestClient
                .post()
                .uri("/workspaces/{slug}/connections", workspace.getWorkspaceSlug())
                .headers(headers)
                .contentType(MediaType.APPLICATION_JSON)
                .bodyValue(Map.of("kind", "OUTLINE", "serverUrl", serverUrl, "apiKey", team + "-key"))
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
        return tokenRequest(connection.getId());
    }

    private WebTestClient.ResponseSpec tokenRequest(long connectionId) {
        return webTestClient
                .get()
                .uri("/workspaces/{slug}/connections/{id}/check", workspace.getWorkspaceSlug(), connectionId)
                .headers(TestAuthUtils.withCurrentUser())
                .exchange();
    }

    /** A request selects its own workspace. Only the direct reads of this test need it. */
    private Optional<OutlineDocument> documentOf(long connection) {
        return fixtureSql
                .first()
                .bind()
                .call(() -> OrganizationJobs.workspace(workspace.getId())
                        .call(() -> documentRepository.findByWorkspaceIdAndConnectionIdAndDocumentId(
                                workspace.getId(), connection, DOCUMENT)));
    }

    private Connection seedActiveOutlineConnection(Workspace ws) {
        return seedActiveOutlineConnection(ws, SERVER_URL, "team-1");
    }

    private Connection seedActiveOutlineConnection(Workspace ws, String serverUrl, String team) {
        Connection seeded = ConnectionFixtures.outline(ws.getId(), serverUrl, team);

        seeded.setCredentials(new BearerToken("outline-token", null), credentialConverter);
        ConnectionFixtures.reachState(seeded, ConnectionState.ACTIVE);
        return connectionRepository.save(seeded);
    }
}
