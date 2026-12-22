package de.tum.cit.aet.hephaestus.connections.scm.gitlab;

import static de.tum.cit.aet.hephaestus.connections.scm.gitlab.GitLabRouteCredentialTest.releaseCandidateRoute;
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

import de.tum.cit.aet.hephaestus.accounts.identity.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.connections.api.ApiCredentialProvider.BearerToken;
import de.tum.cit.aet.hephaestus.connections.api.ConnectionProblemType;
import de.tum.cit.aet.hephaestus.connections.api.HookSet;
import de.tum.cit.aet.hephaestus.connections.api.IntegrationState;
import de.tum.cit.aet.hephaestus.connections.connection.Connection;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionFixtures;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionHookFixtures;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionHooks;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionRepository;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionService;
import de.tum.cit.aet.hephaestus.connections.connection.CredentialBundleConverter;
import de.tum.cit.aet.hephaestus.connections.connection.IntegrationAttentionService;
import de.tum.cit.aet.hephaestus.connections.connection.ReplaceToken;
import de.tum.cit.aet.hephaestus.connections.repair.ProviderResourceRepairDispatcher;
import de.tum.cit.aet.hephaestus.connections.scm.gitlab.GitLabWebhookClient.Delivery;
import de.tum.cit.aet.hephaestus.connections.scm.gitlab.GitLabWebhookClient.WebhookConfig;
import de.tum.cit.aet.hephaestus.connections.scm.gitlab.GitLabWebhookClient.WebhookInfo;
import de.tum.cit.aet.hephaestus.connections.scm.gitlab.connect.GitLabConfig;
import de.tum.cit.aet.hephaestus.connections.webhook.WebhookProperties;
import de.tum.cit.aet.hephaestus.platform.security.ScmOrigin;
import de.tum.cit.aet.hephaestus.platform.web.PublicApiUrls;
import de.tum.cit.aet.hephaestus.testconfig.BaseIntegrationTest;
import de.tum.cit.aet.hephaestus.testconfig.PublicAddressRows;
import de.tum.cit.aet.hephaestus.testconfig.ScheduledLocks;
import de.tum.cit.aet.hephaestus.testconfig.WorkspaceTestFixtures;
import de.tum.cit.aet.hephaestus.workspaces.WorkspaceRepository;
import de.tum.cit.aet.hephaestus.workspaces.spi.WorkspaceProviderAccounts.SourceAccount;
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
 * A connection that an upgrade finds with a revoked token and the group hook of a 1.0 release candidate, which records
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
    private WebhookProperties properties;

    @Autowired
    private ConnectionRepository connections;

    @Autowired
    private ConnectionHooks hooks;

    @Autowired
    private WorkspaceRepository workspaces;

    @Autowired
    private CredentialBundleConverter converter;

    @Autowired
    private ConnectionService lifecycle;

    @Autowired
    private IntegrationAttentionService attention;

    @Autowired
    private ReplaceToken tokens;

    @Autowired
    private GitLabWebhookService webhooks;

    @Autowired
    private ProviderResourceRepairDispatcher dispatcher;

    @Autowired
    private TransactionTemplate transactions;

    @Autowired
    private JdbcTemplate jdbc;

    @Autowired
    private GitLabWebhookClient provider;

    /** The group's hooks at GitLab, each with the URL that it posts to. */
    private final Map<Long, String> gitlab = new ConcurrentHashMap<>();

    /** What the connection held when GitLab was asked to delete a hook. */
    private volatile @Nullable HookSet heldAtRemoval;

    /** Runs while a removal reads the group's hooks. A read at the same time runs it too, so neither goes on before it. */
    private volatile @Nullable Runnable duringTheRemovalRead;

    private volatile int refusal = 401;
    private Connection connection;
    private long workspaceId;
    private HookSet migrated;

    @BeforeEach
    void setUp() {
        databaseTestUtils.cleanDatabase();
        PublicAddressRows.belongTo(jdbc, urls);
        reset(provider);
        var workspace = workspaces.save(WorkspaceTestFixtures.activeWorkspace("hook-recovery"));
        workspaceId = workspace.getId();
        var starting = new Connection(
                workspaceId,
                IntegrationKind.GITLAB,
                "https://gitlab.example.test",
                new GitLabConfig("https://gitlab.example.test", GROUP, null));
        ConnectionFixtures.reachState(starting, IntegrationState.ACTIVE);
        starting.setCredentials(new BearerToken(REVOKED, null), converter);
        connection = connections.save(starting);
        migrated = ConnectionHookFixtures.groupHook(OLD_HOOK, null);
        ConnectionHookFixtures.store(transactions, connections, hooks, workspaceId, connection.getId(), migrated);
        gitlab.put(OLD_HOOK, releaseCandidateUrl());
        fakeGitLab();
        attention.observeCredential(IntegrationKind.GITLAB, workspaceId, REVOKED, true);
        assertThat(ConnectionFixtures.problemsOf(current())).containsExactly(ConnectionProblemType.CREDENTIAL_REFUSED);
    }

    @AfterEach
    void resetProvider() {
        reset(provider);
    }

    @Test
    void shouldReplaceTheHookAndThenRemoveItOnceAWorkingTokenIsStored() {
        check();
        assertTheOldHookIsUntouched();

        storeWorkingToken();
        assertThat(ConnectionFixtures.problemsOf(current())).isEmpty();
        assertTheOldHookIsUntouched();

        check();

        assertThat(ConnectionHookFixtures.nativeIds(held())).containsExactly(Long.toString(NEW_HOOK));
        assertThat(held().registration()).isNotEqualTo(migrated.registration());
        await().atMost(Duration.ofSeconds(20)).untilAsserted(() -> {
            sweep();
            assertThat(gitlab).containsOnlyKeys(NEW_HOOK);
        });
        assertThat(heldAtRemoval).as("the replacement was adopted first").isEqualTo(held());
        assertThat(current().getState()).isEqualTo(IntegrationState.ACTIVE);
    }

    /** GitLab hides the hook from this token, refuses group hooks, and no project is monitored. */
    @Test
    void shouldKeepTheHookWhenNothingCanReplaceIt() {
        refusal = 404;

        check();

        assertTheOldHookIsUntouched();

        storeWorkingToken();
        check();
        assertThat(ConnectionHookFixtures.nativeIds(held())).containsExactly(Long.toString(NEW_HOOK));
    }

    /** The signed address with a change, or the address from before each connection had its own. */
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

        assertThat(ConnectionHookFixtures.nativeIds(held())).containsExactly(Long.toString(NEW_HOOK));
        await().atMost(Duration.ofSeconds(20)).untilAsserted(() -> {
            sweep();
            assertThat(repairs()).containsExactly("NEEDS_AUTHORIZATION");
        });
        assertThat(gitlab).containsOnlyKeys(OLD_HOOK, NEW_HOOK);
        verify(provider, never()).deregisterGroupWebhookWithCredentials(anyString(), anyString(), anyLong(), anyLong());
    }

    /** A server that is already on a newer routing key registered it. */
    @Test
    void shouldLeaveAHookOfAnUnknownRoutingKey() {
        gitlab.put(OLD_HOOK, releaseCandidateUrl("another-routing-secret-of-a-newer-server"));
        storeWorkingToken();

        check();
        sweep();

        assertTheOldHookIsUntouched();
    }

    /** A copy of the database at its own address holds the hook of the installation that it was copied from. */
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
        assertThat(ConnectionHookFixtures.nativeIds(held())).containsExactly(Long.toString(NEW_HOOK));
        assertThat(ConnectionFixtures.problemsOf(current())).isEmpty();
    }

    /** A real move: the hook is this installation's, so the new one replaces it and the old one is removed. */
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

        assertThat(ConnectionHookFixtures.nativeIds(held())).containsExactly(Long.toString(NEW_HOOK));
        assertThat(gitlab.get(NEW_HOOK)).startsWith(urls.originUri("").toString());
        await().atMost(Duration.ofSeconds(20)).untilAsserted(() -> {
            sweep();
            assertThat(gitlab).containsOnlyKeys(NEW_HOOK);
        });
        assertThat(ConnectionFixtures.problemsOf(current())).isEmpty();
    }

    @Test
    void shouldKeepTheRemovalDueWhenAnAdminHoldsChangesWhileItReadsTheHooks() {
        gitlab.put(OLD_HOOK, OLD_ORIGIN + URI.create(releaseCandidateUrl()).getRawPath());
        storeWorkingToken();
        PublicAddressRows.confirmMove(jdbc, urls);
        duringTheRemovalRead = () -> PublicAddressRows.hold(jdbc);

        check();

        await().atMost(Duration.ofSeconds(20)).untilAsserted(() -> {
            sweep();
            assertThat(duringTheRemovalRead).as("a removal read the hooks").isNull();
            assertThat(repairs()).containsExactly("PENDING");
        });
        assertThat(gitlab).containsOnlyKeys(OLD_HOOK, NEW_HOOK);

        PublicAddressRows.confirmMove(jdbc, urls);

        await().atMost(Duration.ofSeconds(20)).untilAsserted(() -> {
            sweep();
            assertThat(gitlab).containsOnlyKeys(NEW_HOOK);
        });
    }

    /** After an upgrade: the first hook that GitLab reports decides, and the same check then goes on. */
    @Test
    void shouldStoreThisAddressAndReplaceTheHookWhenNoAddressIsStoredAndTheHookPostsHere() {
        storeWorkingToken();
        PublicAddressRows.becomeUndecided(jdbc, urls);

        check();

        assertThat(PublicAddressRows.stored(jdbc))
                .isEqualTo(ScmOrigin.of(urls.originUri("").toString()).orElseThrow());
        assertThat(ConnectionHookFixtures.nativeIds(held())).containsExactly(Long.toString(NEW_HOOK));
    }

    @Test
    void shouldStoreTheOtherAddressAndSendNothingWhenNoAddressIsStoredAndTheHookPostsThere() {
        gitlab.put(OLD_HOOK, OLD_ORIGIN + URI.create(releaseCandidateUrl()).getRawPath());
        storeWorkingToken();
        PublicAddressRows.becomeUndecided(jdbc, urls);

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
        storeWorkingToken();
        PublicAddressRows.becomeUndecided(jdbc, urls);

        check();

        assertThat(PublicAddressRows.stored(jdbc)).isNull();
        assertThat(gitlab).isEmpty();
        assertThat(held()).isEqualTo(migrated);
        assertThat(repairs()).isEmpty();

        PublicAddressRows.confirmMove(jdbc, urls);
        check();

        assertThat(gitlab).containsOnlyKeys(NEW_HOOK);
    }

    private void assertTheOldHookIsUntouched() {
        assertThat(held()).isEqualTo(migrated);
        assertThat(repairs()).isEmpty();
        assertThat(gitlab).containsOnlyKeys(OLD_HOOK);
        verify(provider, never()).registerGroupWebhook(anyLong(), anyLong(), any());
        verify(provider, never()).deregisterGroupWebhookWithCredentials(anyString(), anyString(), anyLong(), anyLong());
    }

    /** GitLab answers each request by the token that the connection holds at that time. */
    private void fakeGitLab() {
        when(provider.getGroupWebhook(eq(workspaceId), eq(GROUP), anyLong())).thenAnswer(call -> {
            long id = call.getArgument(2);
            if (refused() && refusal == 404) return Optional.empty();
            requireWorkingToken();
            return Optional.ofNullable(gitlab.get(id)).map(url -> new WebhookInfo(id, url));
        });
        when(provider.listGroupWebhooks(workspaceId, GROUP)).thenAnswer(call -> {
            requireWorkingToken();
            return listed();
        });
        when(provider.registerGroupWebhook(eq(workspaceId), eq(GROUP), any(WebhookConfig.class)))
                .thenAnswer(call -> {
                    requireWorkingToken();
                    WebhookConfig created = call.getArgument(2);
                    gitlab.put(NEW_HOOK, created.url());
                    return new WebhookInfo(NEW_HOOK, created.url());
                });
        when(provider.latestDelivery(anyLong(), any(), anyLong(), anyLong())).thenReturn(Delivery.NO_EVENTS);
        when(provider.listGroupWebhooksWithCredentials(anyString(), anyString(), eq(GROUP)))
                .thenAnswer(call -> {
                    Runnable step = duringTheRemovalRead;
                    if (step != null) step.run();
                    duringTheRemovalRead = null;
                    return listed();
                });
        when(provider.deregisterGroupWebhookWithCredentials(anyString(), anyString(), eq(GROUP), anyLong()))
                .thenAnswer(call -> {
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
                .findBearerToken(workspaceId, connection.getId())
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
        ScheduledLocks.free(jdbc, GitLabWebhookService.class, "checkWebhookHealth");
        webhooks.checkWebhookHealth();
    }

    private void sweep() {
        jdbc.update("UPDATE provider_resource_repair SET next_attempt_at = TIMESTAMP '1970-01-01'");
        ScheduledLocks.free(jdbc, ProviderResourceRepairDispatcher.class, "reconcile");
        dispatcher.reconcile();
    }

    private List<@Nullable String> repairs() {
        return jdbc.queryForList(
                "SELECT r.state FROM provider_resource_repair r JOIN connection_provider_repair c ON c.repair_id = r.id"
                        + " WHERE c.connection_id = ?",
                String.class,
                connection.getId());
    }

    private HookSet held() {
        return hooks.find(workspaceId, connection.getId());
    }

    private Connection current() {
        return connections
                .findByIdAndWorkspaceId(connection.getId(), workspaceId)
                .orElseThrow();
    }

    /** The URL that a release candidate gave this connection: its route names the owner and no hook. */
    private String releaseCandidateUrl() {
        return releaseCandidateUrl(Objects.requireNonNull(properties.routing().secret()));
    }

    private String releaseCandidateUrl(String secret) {
        String groupPath = Objects.requireNonNull(
                SourceAccount.from(workspaces.findById(workspaceId).orElseThrow())
                        .accountLogin());
        var route = new GitLabHookRoute(
                connection.getId(),
                workspaceId,
                "https://gitlab.example.test",
                GROUP,
                groupPath,
                UUID.randomUUID(),
                UUID.randomUUID(),
                null);
        return urls.originUri(GitLabConnectionWebhookController.PATH_PREFIX + "{connectionId}/", connection.getId())
                + releaseCandidateRoute(secret, route);
    }
}
