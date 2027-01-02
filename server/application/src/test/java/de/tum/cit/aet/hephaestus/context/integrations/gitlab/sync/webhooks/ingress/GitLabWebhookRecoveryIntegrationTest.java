package de.tum.cit.aet.hephaestus.context.integrations.gitlab.sync.webhooks.ingress;

import static de.tum.cit.aet.hephaestus.context.integrations.gitlab.sync.webhooks.ingress.GitLabWebhookSecretTokenTest.releaseCandidateRoute;
import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.reset;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import de.tum.cit.aet.hephaestus.accounts.identities.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.context.connections.cleanup.ProviderResourceCleanupDispatcher;
import de.tum.cit.aet.hephaestus.context.connections.connection.Connection;
import de.tum.cit.aet.hephaestus.context.connections.connection.ConnectionFixtures;
import de.tum.cit.aet.hephaestus.context.connections.connection.ConnectionProblemService;
import de.tum.cit.aet.hephaestus.context.connections.connection.ConnectionProblemType;
import de.tum.cit.aet.hephaestus.context.connections.connection.ConnectionRepository;
import de.tum.cit.aet.hephaestus.context.connections.connection.ConnectionService;
import de.tum.cit.aet.hephaestus.context.connections.connection.ConnectionState;
import de.tum.cit.aet.hephaestus.context.connections.connection.ConnectionWebhookFixtures;
import de.tum.cit.aet.hephaestus.context.connections.connection.ConnectionWebhooks;
import de.tum.cit.aet.hephaestus.context.connections.connection.ReplaceToken;
import de.tum.cit.aet.hephaestus.context.connections.connection.WebhookRegistrar;
import de.tum.cit.aet.hephaestus.context.connections.connection.encryption.CredentialBundleConverter;
import de.tum.cit.aet.hephaestus.context.connections.contract.ProviderWriteGuard;
import de.tum.cit.aet.hephaestus.context.connections.integrations.CredentialBundle.BearerToken;
import de.tum.cit.aet.hephaestus.context.connections.integrations.WebhookRoutingProperties;
import de.tum.cit.aet.hephaestus.context.connections.integrations.WebhookSet;
import de.tum.cit.aet.hephaestus.context.integrations.gitlab.connections.client.GitLabWebhookClient;
import de.tum.cit.aet.hephaestus.context.integrations.gitlab.connections.client.GitLabWebhookClient.Delivery;
import de.tum.cit.aet.hephaestus.context.integrations.gitlab.connections.client.GitLabWebhookClient.WebhookConfig;
import de.tum.cit.aet.hephaestus.context.integrations.gitlab.connections.client.GitLabWebhookClient.WebhookInfo;
import de.tum.cit.aet.hephaestus.context.integrations.gitlab.connections.connection.GitLabConfig;
import de.tum.cit.aet.hephaestus.organizations.workspaces.AccountType;
import de.tum.cit.aet.hephaestus.organizations.workspaces.WorkspaceRepository;
import de.tum.cit.aet.hephaestus.platform.security.PublicApiUrls;
import de.tum.cit.aet.hephaestus.platform.security.ScmOrigin;
import de.tum.cit.aet.hephaestus.testconfig.BaseIntegrationTest;
import de.tum.cit.aet.hephaestus.testconfig.FixtureSql;
import de.tum.cit.aet.hephaestus.testconfig.PublicAddressRows;
import de.tum.cit.aet.hephaestus.testconfig.ScheduledLocks;
import de.tum.cit.aet.hephaestus.testconfig.UnboundEntryPoint;
import de.tum.cit.aet.hephaestus.testconfig.WaitingConnectionReads;
import de.tum.cit.aet.hephaestus.testconfig.WorkspaceTestFixtures;
import java.net.URI;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.HttpHeaders;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.web.reactive.function.client.WebClientResponseException;

/**
 * A connection that an upgrade finds with a revoked token and the group webhook of a 1.0 release candidate, which records
 * no ownership. The health check runs with the real coordination, and only GitLab is a fake.
 */
class GitLabWebhookRecoveryIntegrationTest extends BaseIntegrationTest {
    private static final long GROUP = 42L;
    private static final long OLD_HOOK = 8944L;
    private static final long NEW_HOOK = 8945L;
    private static final String OLD_ORIGIN = "https://original.example.test";
    private static final String REVOKED = "revoked-test-token";

    @Autowired
    private PublicApiUrls urls;

    @Autowired
    private WebhookRoutingProperties routing;

    @Autowired
    private ConnectionRepository connections;

    @Autowired
    private ConnectionWebhooks connectionWebhooks;

    @Autowired
    private WorkspaceRepository workspaces;

    @Autowired
    private CredentialBundleConverter converter;

    @Autowired
    private ConnectionService lifecycle;

    @Autowired
    private ConnectionProblemService problem;

    @Autowired
    private ReplaceToken tokens;

    @Autowired
    private WebhookRegistrar registrar;

    @Autowired
    private GitLabWebhookSetup setup;

    @Autowired
    private ProviderResourceCleanupDispatcher dispatcher;

    @Autowired
    private TransactionTemplate transactions;

    @Autowired
    @FixtureSql.Rows
    private JdbcTemplate jdbc;

    @Autowired
    @FixtureSql.Rows
    private JdbcTemplate fixtureRows;

    @Autowired
    private WaitingConnectionReads reads;

    @Autowired
    private GitLabWebhookClient provider;

    /** The group's webhooks at GitLab, each with the URL that it posts to. */
    private final Map<Long, String> gitlab = new ConcurrentHashMap<>();

    /** What the connection held when GitLab was asked to delete a webhook. */
    private volatile @Nullable WebhookSet heldAtRemoval;

    /** Runs while a removal reads the group's webhooks. A read at the same time runs it too, so neither goes on before it. */
    private volatile @Nullable Runnable duringTheRemovalRead;

    private volatile int refusal = 401;
    private Connection connection;
    private long workspaceId;
    private WebhookSet migrated;

    @BeforeEach
    void setUp() {
        databaseTestUtils.cleanDatabase();
        // The test calls these itself. The dispatcher under test keeps its own and starts without an organization.
        connections = fixtureSql.asCaller(connections);
        connectionWebhooks = fixtureSql.asCaller(connectionWebhooks);
        workspaces = fixtureSql.asCaller(workspaces);
        tokens = fixtureSql.asCaller(tokens);
        registrar = fixtureSql.asCaller(registrar);
        reads = fixtureSql.asCaller(reads);
        PublicAddressRows.belongTo(jdbc, urls);
        reset(provider);
        var workspace = workspaces.save(WorkspaceTestFixtures.activeWorkspace("hook-recovery"));
        workspaceId = workspace.getId();
        var starting = new Connection(
                workspaceId, IntegrationKind.GITLAB, new GitLabConfig("https://gitlab.example.test", GROUP, null));
        ConnectionFixtures.confirmRoot(
                starting,
                new Connection.Root(GROUP, AccountType.ORG, Objects.requireNonNull(workspace.getAccountLogin()), null));
        ConnectionFixtures.reachState(starting, ConnectionState.ACTIVE);
        starting.setCredentials(new BearerToken(REVOKED, null), converter);
        connection = connections.save(starting);
        migrated = ConnectionWebhookFixtures.groupHook(OLD_HOOK, null);
        ConnectionWebhookFixtures.store(
                transactions, connections, connectionWebhooks, workspaceId, connection.getId(), migrated);
        gitlab.put(OLD_HOOK, releaseCandidateUrl());
        fakeGitLab();
        problem.observeCredential(IntegrationKind.GITLAB, workspaceId, REVOKED, true);
        assertThat(ConnectionFixtures.problemsOf(current())).containsExactly(ConnectionProblemType.CREDENTIAL_REFUSED);
    }

    @AfterEach
    void resetProvider() {
        reset(provider);
    }

    /** The receiver no longer accepts the webhook. No later check, restart or action of an admin is needed. */
    @UnboundEntryPoint
    @Test
    void shouldReplaceTheHookSyncAndRemoveTheOldOneAsSoonAsAWorkingTokenIsStored() {
        check();
        assertTheOldHookIsUntouched();

        storeWorkingToken();

        await().atMost(Duration.ofSeconds(20)).untilAsserted(() -> {
            assertThat(ConnectionWebhookFixtures.nativeIds(held())).containsExactly(Long.toString(NEW_HOOK));
            assertThat(reads.afterAGap(workspaceId)).isNotEmpty();
        });
        reads.afterAGap(workspaceId).forEach(reads::start);
        assertThat(syncs()).as("it reads what the refused events said").containsExactly("RECONCILIATION LIFECYCLE");
        assertThat(ConnectionFixtures.problemsOf(current())).isEmpty();
        assertThat(held().registration()).isNotEqualTo(migrated.registration());
        await().atMost(Duration.ofSeconds(20)).untilAsserted(() -> {
            sweep();
            assertThat(gitlab).containsOnlyKeys(NEW_HOOK);
        });
        assertThat(heldAtRemoval).as("the replacement was adopted first").isEqualTo(held());
        assertThat(current().getState()).isEqualTo(ConnectionState.ACTIVE);
    }

    /** GitLab hides the webhook from this token, refuses group webhooks, and no project is monitored. */
    @Test
    void shouldKeepTheHookWhenNothingCanReplaceIt() {
        refusal = 404;

        check();

        assertTheOldHookIsUntouched();

        storeWorkingToken();
        check();
        assertThat(ConnectionWebhookFixtures.nativeIds(held())).containsExactly(Long.toString(NEW_HOOK));
    }

    /** The signed address with a change, or the address from before each connection had its own. */
    @UnboundEntryPoint
    @ParameterizedTest
    @ValueSource(booleans = {true, false})
    void shouldNotRemoveAHookThatDoesNotProveItsOwner(boolean signed) {
        gitlab.put(
                OLD_HOOK,
                signed
                        ? releaseCandidateUrl() + "-changed"
                        : urls.originUri("/webhooks/gitlab").toString());
        storeWorkingToken();

        check();

        assertThat(ConnectionWebhookFixtures.nativeIds(held())).containsExactly(Long.toString(NEW_HOOK));
        await().atMost(Duration.ofSeconds(20)).untilAsserted(() -> {
            sweep();
            assertThat(operations()).containsExactly("NEEDS_AUTHORIZATION");
        });
        assertThat(gitlab).containsOnlyKeys(OLD_HOOK, NEW_HOOK);
        verify(provider, never())
                .deregisterGroupWebhookWithCredentials(anyString(), anyString(), anyLong(), anyLong(), any());
    }

    /** A server that is already on a newer routing key registered it. */
    @UnboundEntryPoint
    @Test
    void shouldLeaveAHookOfAnUnknownRoutingKey() {
        gitlab.put(OLD_HOOK, releaseCandidateUrl("another-routing-secret-of-a-newer-server"));
        storeWorkingToken();

        check();
        sweep();

        assertTheOldHookIsUntouched();
    }

    /** A copy of the database at its own address holds the webhook of the installation that it was copied from. */
    @UnboundEntryPoint
    @Test
    void shouldLeaveAHookAtAnotherPublicAddressUntilItIsDeletedAtGitLab() {
        gitlab.put(OLD_HOOK, OLD_ORIGIN + URI.create(releaseCandidateUrl()).getRawPath());
        storeWorkingToken();

        check();
        sweep();
        assertTheOldHookIsUntouched();
        assertThat(ConnectionFixtures.problemsOf(current()))
                .containsExactly(ConnectionProblemType.WEBHOOK_AT_OTHER_ADDRESS);

        gitlab.clear();
        check();

        assertThat(gitlab).containsOnlyKeys(NEW_HOOK);
        assertThat(ConnectionWebhookFixtures.nativeIds(held())).containsExactly(Long.toString(NEW_HOOK));
        assertThat(ConnectionFixtures.problemsOf(current())).isEmpty();
    }

    /** A real move: the webhook is this instance's, so the new one replaces it and the old one is removed. */
    @UnboundEntryPoint
    @Test
    void shouldReplaceAndRemoveTheHookAtTheOldAddressAfterTheConfirmedMove() {
        gitlab.put(OLD_HOOK, OLD_ORIGIN + URI.create(releaseCandidateUrl()).getRawPath());
        storeWorkingToken();
        PublicAddressRows.store(jdbc, OLD_ORIGIN);

        check();
        sweep();
        assertTheOldHookIsUntouched();

        PublicAddressRows.confirmMove(jdbc, urls);
        check();

        assertThat(ConnectionWebhookFixtures.nativeIds(held())).containsExactly(Long.toString(NEW_HOOK));
        assertThat(gitlab.get(NEW_HOOK)).startsWith(urls.originUri("").toString());
        await().atMost(Duration.ofSeconds(20)).untilAsserted(() -> {
            sweep();
            assertThat(gitlab).containsOnlyKeys(NEW_HOOK);
        });
        assertThat(ConnectionFixtures.problemsOf(current())).isEmpty();
    }

    @UnboundEntryPoint
    @Test
    void shouldKeepTheRemovalDueWhenAnAdminHoldsChangesWhileItReadsTheHooks() {
        gitlab.put(OLD_HOOK, OLD_ORIGIN + URI.create(releaseCandidateUrl()).getRawPath());
        storeWorkingToken();
        duringTheRemovalRead = () -> PublicAddressRows.hold(jdbc);
        PublicAddressRows.confirmMove(jdbc, urls);

        check();

        await().atMost(Duration.ofSeconds(20)).untilAsserted(() -> {
            sweep();
            assertThat(duringTheRemovalRead).as("a removal read the webhooks").isNull();
            assertThat(operations()).containsExactly("PENDING");
        });
        assertThat(gitlab).containsOnlyKeys(OLD_HOOK, NEW_HOOK);

        PublicAddressRows.confirmMove(jdbc, urls);

        await().atMost(Duration.ofSeconds(20)).untilAsserted(() -> {
            sweep();
            assertThat(gitlab).containsOnlyKeys(NEW_HOOK);
        });
    }

    /** After an upgrade: the first webhook that GitLab reports decides, and the same check then goes on. */
    @Test
    void shouldStoreThisAddressAndReplaceTheHookWhenNoAddressIsStoredAndTheHookPostsHere() {
        PublicAddressRows.becomeUndecided(jdbc, urls);
        storeWorkingToken();

        check();

        assertThat(PublicAddressRows.stored(jdbc))
                .isEqualTo(ScmOrigin.of(urls.originUri("").toString()).orElseThrow());
        assertThat(ConnectionWebhookFixtures.nativeIds(held())).containsExactly(Long.toString(NEW_HOOK));
    }

    @UnboundEntryPoint
    @Test
    void shouldStoreTheOtherAddressAndSendNothingWhenNoAddressIsStoredAndTheHookPostsThere() {
        gitlab.put(OLD_HOOK, OLD_ORIGIN + URI.create(releaseCandidateUrl()).getRawPath());
        PublicAddressRows.becomeUndecided(jdbc, urls);
        storeWorkingToken();

        check();
        sweep();

        assertThat(PublicAddressRows.stored(jdbc)).isEqualTo(OLD_ORIGIN);
        assertTheOldHookIsUntouched();
        assertThat(ConnectionFixtures.problemsOf(current()))
                .containsExactly(ConnectionProblemType.WEBHOOK_AT_OTHER_ADDRESS);
    }

    /** Nothing shows the address, so an instance admin decides. */
    @Test
    void shouldSendNothingWhenNoAddressIsStoredAndGitLabNoLongerHasTheHook() {
        gitlab.clear();
        PublicAddressRows.becomeUndecided(jdbc, urls);
        storeWorkingToken();

        check();

        assertThat(PublicAddressRows.stored(jdbc)).isNull();
        assertThat(gitlab).isEmpty();
        assertThat(held()).isEqualTo(migrated);
        assertThat(operations()).isEmpty();

        PublicAddressRows.confirmMove(jdbc, urls);
        check();

        assertThat(gitlab).containsOnlyKeys(NEW_HOOK);
    }

    private void assertTheOldHookIsUntouched() {
        assertThat(held()).isEqualTo(migrated);
        assertThat(operations()).isEmpty();
        assertThat(gitlab).containsOnlyKeys(OLD_HOOK);
        verify(provider, never()).registerGroupWebhook(anyLong(), anyLong(), anyLong(), any());
        verify(provider, never())
                .deregisterGroupWebhookWithCredentials(anyString(), anyString(), anyLong(), anyLong(), any());
    }

    /** GitLab answers each request by the token that the connection holds at that time. */
    private void fakeGitLab() {
        when(provider.getGroupWebhook(eq(workspaceId), eq(connection.getId()), eq(GROUP), anyLong()))
                .thenAnswer(call -> {
                    long id = call.getArgument(3);
                    if (refused() && refusal == 404) return Optional.empty();
                    requireWorkingToken();
                    return Optional.ofNullable(gitlab.get(id)).map(url -> new WebhookInfo(id, url));
                });
        when(provider.listGroupWebhooks(workspaceId, connection.getId(), GROUP)).thenAnswer(call -> {
            requireWorkingToken();
            return listed();
        });
        when(provider.registerGroupWebhook(
                        eq(workspaceId), eq(connection.getId()), eq(GROUP), any(WebhookConfig.class)))
                .thenAnswer(call -> {
                    requireWorkingToken();
                    WebhookConfig created = call.getArgument(3);
                    gitlab.put(NEW_HOOK, created.url());
                    return new WebhookInfo(NEW_HOOK, created.url());
                });
        when(provider.latestDelivery(anyLong(), anyLong(), any(), anyLong(), anyLong()))
                .thenReturn(Delivery.NO_EVENTS);
        when(provider.listGroupWebhooksWithCredentials(anyString(), anyString(), eq(GROUP)))
                .thenAnswer(call -> {
                    Runnable step = duringTheRemovalRead;
                    if (step != null) step.run();
                    duringTheRemovalRead = null;
                    return listed();
                });
        when(provider.deregisterGroupWebhookWithCredentials(anyString(), anyString(), eq(GROUP), anyLong(), any()))
                .thenAnswer(call -> {
                    call.getArgument(4, ProviderWriteGuard.class).requireAllowed("gitlab.webhook.delete");
                    heldAtRemoval = held();
                    return gitlab.remove((long) call.getArgument(3)) != null;
                });
    }

    private List<WebhookInfo> listed() {
        return gitlab.entrySet().stream()
                .map(hook -> new WebhookInfo(hook.getKey(), hook.getValue()))
                .toList();
    }

    private boolean refused() {
        return lifecycle
                .findAccessToken(workspaceId, connection.getId())
                .map(token -> token.token().equals(REVOKED))
                .orElse(true);
    }

    private void requireWorkingToken() {
        if (refused())
            throw WebClientResponseException.create(refusal, "Refused", HttpHeaders.EMPTY, new byte[0], null);
    }

    private void storeWorkingToken() {
        ConnectionFixtures.storeToken(tokens, connections, workspaceId, IntegrationKind.GITLAB, "working-test-token");
    }

    private void check() {
        registrar.check(workspaceId, setup, true, Duration.ofMinutes(1));
    }

    private void sweep() {
        fixtureRows.update("UPDATE provider_resource_operation SET next_attempt_at = TIMESTAMP '1970-01-01'");
        ScheduledLocks.free(jdbc, ProviderResourceCleanupDispatcher.class, "reconcile");
        dispatcher.reconcile();
    }

    private List<@Nullable String> syncs() {
        return fixtureRows.queryForList(
                "SELECT type || ' ' || trigger_source FROM sync_job WHERE connection_id = ?",
                String.class,
                connection.getId());
    }

    private List<@Nullable String> operations() {
        return fixtureRows.queryForList(
                "SELECT r.state FROM provider_resource_operation r JOIN provider_resource_operation_owner c ON c.operation_id = r.id"
                        + " WHERE c.connection_id = ?",
                String.class,
                connection.getId());
    }

    private WebhookSet held() {
        return connectionWebhooks.find(workspaceId, connection.getId());
    }

    private Connection current() {
        return connections
                .findByIdAndWorkspaceId(connection.getId(), workspaceId)
                .orElseThrow();
    }

    /** The URL that a release candidate gave this connection: its route names the owner and no webhook. */
    private String releaseCandidateUrl() {
        return releaseCandidateUrl(Objects.requireNonNull(routing.signingKey()));
    }

    private String releaseCandidateUrl(String secret) {
        String groupPath = Objects.requireNonNull(
                workspaces.findById(workspaceId).orElseThrow().getAccountLogin());
        var route = new GitLabWebhookRoute(
                connection.getId(),
                workspaceId,
                "https://gitlab.example.test",
                GROUP,
                UUID.randomUUID(),
                UUID.randomUUID(),
                null);
        return urls.originUri(GitLabWebhookSignatureVerifier.PATH_PREFIX + "{connectionId}/", connection.getId())
                + releaseCandidateRoute(secret, route, groupPath);
    }
}
