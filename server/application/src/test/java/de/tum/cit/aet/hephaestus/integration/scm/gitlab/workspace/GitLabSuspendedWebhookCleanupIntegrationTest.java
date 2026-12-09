package de.tum.cit.aet.hephaestus.integration.scm.gitlab.workspace;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.awaitility.Awaitility.await;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.reset;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import de.tum.cit.aet.hephaestus.core.web.PublicApiUrls;
import de.tum.cit.aet.hephaestus.integration.core.connection.Connection;
import de.tum.cit.aet.hephaestus.integration.core.connection.ConnectionConfig.GitLabConfig;
import de.tum.cit.aet.hephaestus.integration.core.connection.ConnectionFixtures;
import de.tum.cit.aet.hephaestus.integration.core.connection.ConnectionRepository;
import de.tum.cit.aet.hephaestus.integration.core.connection.ConnectionService;
import de.tum.cit.aet.hephaestus.integration.core.connection.ConnectionService.TransitionRequest;
import de.tum.cit.aet.hephaestus.integration.core.connection.CredentialBundleConverter;
import de.tum.cit.aet.hephaestus.integration.core.connection.repair.ConnectionProviderRepairRepository;
import de.tum.cit.aet.hephaestus.integration.core.connection.repair.ProviderResourceRepairDispatcher;
import de.tum.cit.aet.hephaestus.integration.core.connection.repair.ProviderResourceRepairRequested;
import de.tum.cit.aet.hephaestus.integration.core.events.ConnectionCredentialsReplacedEvent;
import de.tum.cit.aet.hephaestus.integration.core.events.ConnectionLifecycleEvent;
import de.tum.cit.aet.hephaestus.integration.core.spi.ApiCredentialProvider.BearerToken;
import de.tum.cit.aet.hephaestus.integration.core.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.integration.core.spi.IntegrationState;
import de.tum.cit.aet.hephaestus.integration.core.spi.ProviderResourceAdapter;
import de.tum.cit.aet.hephaestus.integration.scm.gitlab.common.GitLabWebhookClient;
import de.tum.cit.aet.hephaestus.integration.scm.gitlab.common.GitLabWebhookClient.WebhookConfig;
import de.tum.cit.aet.hephaestus.integration.scm.gitlab.common.GitLabWebhookClient.WebhookInfo;
import de.tum.cit.aet.hephaestus.testconfig.BaseIntegrationTest;
import de.tum.cit.aet.hephaestus.testconfig.HeldTransaction;
import de.tum.cit.aet.hephaestus.testconfig.ScheduledLocks;
import de.tum.cit.aet.hephaestus.testconfig.WorkspaceTestFixtures;
import de.tum.cit.aet.hephaestus.workspace.WorkspaceRepository;
import java.time.Duration;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicLong;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.dao.TransientDataAccessResourceException;
import org.springframework.http.HttpHeaders;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.web.reactive.function.client.WebClientResponseException;

class GitLabSuspendedWebhookCleanupIntegrationTest extends BaseIntegrationTest {
    private static final AtomicLong HOOK_IDS = new AtomicLong(10_000_000);
    private static final String OTHER_KEY = "fedcba9876543210fedcba9876543210";
    private final long firstId = HOOK_IDS.incrementAndGet();
    private final long secondId = HOOK_IDS.incrementAndGet();

    @Autowired
    private PublicApiUrls urls;

    @Autowired
    private ConnectionRepository connections;

    @Autowired
    private WorkspaceRepository workspaces;

    @Autowired
    private CredentialBundleConverter converter;

    @Autowired
    private ConnectionService lifecycle;

    @Autowired
    private GitLabWebhookService webhooks;

    @Autowired
    private GitLabSuspendedWebhookCleanup cleanup;

    @Autowired
    private GitLabConnectionStateListener listener;

    @Autowired
    private TransactionTemplate transactions;

    @Autowired
    private JdbcTemplate jdbc;

    @Autowired
    private ProviderResourceRepairDispatcher dispatcher;

    @Autowired
    private ConnectionProviderRepairRepository references;

    @Autowired
    private GitLabWebhookClient provider;

    private final ConcurrentHashMap<Long, String> upstreamHooks = new ConcurrentHashMap<>();
    private final AtomicBoolean unavailable = new AtomicBoolean();
    private final ConcurrentHashMap<Long, AtomicInteger> deletions = new ConcurrentHashMap<>();

    @BeforeEach
    void providerRemovesOnlyOwnedHooks() {
        reset(provider);
        when(provider.listGroupWebhooksWithCredentials(anyString(), anyString(), anyLong()))
                .thenAnswer(call -> {
                    if (unavailable.get()) throw new IllegalStateException("provider echoed cleanup-test-token");
                    return upstreamHooks.entrySet().stream()
                            .map(hook -> new WebhookInfo(hook.getKey(), hook.getValue()))
                            .toList();
                });
        when(provider.deregisterGroupWebhookWithCredentials(anyString(), anyString(), anyLong(), anyLong()))
                .thenAnswer(call -> {
                    Long id = call.getArgument(3);
                    upstreamHooks.remove(id);
                    deletions
                            .computeIfAbsent(id, ignored -> new AtomicInteger())
                            .incrementAndGet();
                    return true;
                });
    }

    @Test
    void shouldRepairALostDeactivationAndKeepAnotherWorkspacesActiveHook() {
        Connection suspended = connection(IntegrationState.SUSPENDED, firstId);
        Connection active = connection(IntegrationState.ACTIVE, secondId);

        reconcile();
        reconcile();

        assertThat(upstreamHooks.keySet()).containsExactly(secondId);
        assertThat(config(suspended).gitlabWebhookId()).isNull();
        assertThat(config(active).gitlabWebhookId()).isEqualTo(secondId);
        assertThat(deletions.get(firstId)).hasValue(1);
        assertThat(lifecycle.findBearerToken(workspace(suspended), suspended.getId()))
                .isPresent();
    }

    @Test
    void shouldRepairARegistrationThatFinishesAfterSuspensionWithoutARecordedHookId() {
        Connection connection = connection(IntegrationState.ACTIVE, null);
        when(provider.listGroupWebhooks(workspace(connection), 42L))
                .thenAnswer(call -> upstreamHooks.entrySet().stream()
                        .map(hook -> new WebhookInfo(hook.getKey(), hook.getValue()))
                        .toList());
        when(provider.registerGroupWebhook(eq(workspace(connection)), eq(42L), any(WebhookConfig.class)))
                .thenAnswer(call -> {
                    state(connection, IntegrationState.SUSPENDED);
                    reconcile();
                    WebhookConfig created = call.getArgument(2);
                    upstreamHooks.put(firstId, created.url());
                    return new WebhookInfo(firstId, created.url());
                });

        assertThat(webhooks.registerWebhook(
                                workspaces.findById(workspace(connection)).orElseThrow())
                        .registered())
                .isFalse();
        assertThat(config(connection).gitlabWebhookId()).isNull();
        reconcile();

        assertThat(upstreamHooks).isEmpty();
        assertThat(current(connection).getState()).isEqualTo(IntegrationState.SUSPENDED);
    }

    @Test
    void shouldRegisterAFreshHookAfterResumeAndKeepItWhenOldCleanupIsRedelivered() {
        Connection connection = connection(IntegrationState.SUSPENDED, firstId);
        cleanup.remove(workspace(connection), connection.getId());
        state(connection, IntegrationState.ACTIVE);
        when(provider.listGroupWebhooks(workspace(connection), 42L))
                .thenAnswer(call -> upstreamHooks.entrySet().stream()
                        .map(hook -> new WebhookInfo(hook.getKey(), hook.getValue()))
                        .toList());
        when(provider.registerGroupWebhook(eq(workspace(connection)), eq(42L), any(WebhookConfig.class)))
                .thenAnswer(call -> {
                    WebhookConfig created = call.getArgument(2);
                    upstreamHooks.put(secondId, created.url());
                    return new WebhookInfo(secondId, created.url());
                });

        assertThat(webhooks.registerWebhook(
                                workspaces.findById(workspace(connection)).orElseThrow())
                        .registered())
                .isTrue();
        cleanup.remove(workspace(connection), connection.getId());
        reconcile();

        assertThat(config(connection).gitlabWebhookId()).isEqualTo(secondId);
        assertThat(upstreamHooks.keySet()).containsExactly(secondId);
    }

    @Test
    void shouldRetainTheStoredIdWhenTheProviderRejectsTheCredential() {
        Connection connection = connection(IntegrationState.SUSPENDED, firstId);
        when(provider.listGroupWebhooksWithCredentials(anyString(), anyString(), anyLong()))
                .thenThrow(
                        WebClientResponseException.create(401, "Unauthorized", HttpHeaders.EMPTY, new byte[0], null));

        reconcile();

        assertThat(config(connection).gitlabWebhookId()).isEqualTo(firstId);
        assertThat(upstreamHooks).containsKey(firstId);
    }

    @Test
    void shouldRetainTheHookUntilADeletionFailureIsReconciled() {
        Connection suspended = connection(IntegrationState.SUSPENDED, firstId);
        unavailable.set(true);

        cleanup.remove(workspace(suspended), suspended.getId());
        reconcile();
        assertThat(config(suspended).gitlabWebhookId()).isEqualTo(firstId);
        assertThat(upstreamHooks.keySet()).containsExactly(firstId);

        unavailable.set(false);
        reconcile();

        assertThat(upstreamHooks).isEmpty();
        assertThat(config(suspended).gitlabWebhookId()).isNull();
    }

    @Test
    void shouldSkipCleanupThatArrivesAfterReactivation() {
        Connection resumed = connection(IntegrationState.SUSPENDED, firstId);
        state(resumed, IntegrationState.ACTIVE);

        cleanup.remove(workspace(resumed), resumed.getId());

        assertThat(upstreamHooks.keySet()).containsExactly(firstId);
        assertThat(config(resumed).gitlabWebhookId()).isEqualTo(firstId);
    }

    @Test
    void shouldRereadStateAfterWaitingForAConcurrentReactivation() throws Exception {
        Connection resumed = connection(IntegrationState.SUSPENDED, firstId);
        HeldTransaction activation =
                HeldTransaction.holdIn(transactions, jdbc, () -> state(resumed, IntegrationState.ACTIVE));
        var removing = CompletableFuture.runAsync(() -> cleanup.remove(workspace(resumed), resumed.getId()));
        activation.commitAfter(removing);
        removing.get(20, TimeUnit.SECONDS);

        assertThat(upstreamHooks.keySet()).containsExactly(firstId);
        assertThat(config(resumed).gitlabWebhookId()).isEqualTo(firstId);
    }

    @Test
    void shouldCaptureCleanupBeforeAReactivationCanRegisterAFreshHook() throws Exception {
        Connection resumed = connection(IntegrationState.SUSPENDED, firstId);
        HeldTransaction removing =
                HeldTransaction.holdIn(transactions, jdbc, () -> cleanup.remove(workspace(resumed), resumed.getId()));
        var activation = CompletableFuture.runAsync(() -> state(resumed, IntegrationState.ACTIVE));
        removing.commitAfter(activation);
        activation.get(20, TimeUnit.SECONDS);

        reconcile();
        assertThat(upstreamHooks).isEmpty();
        // This fixture writes state directly. Production activation detaches this old metadata.
        assertThat(current(resumed).getState()).isEqualTo(IntegrationState.ACTIVE);
    }

    @Test
    @ExtendWith(OutputCaptureExtension.class)
    void shouldRetainDurableIntentWhenTheDeactivationWakeIsLost(CapturedOutput output) {
        Connection suspended = connection(IntegrationState.ACTIVE, firstId);
        unavailable.set(true);
        lifecycle.transition(
                suspended,
                new TransitionRequest(IntegrationState.SUSPENDED, "CREDENTIAL_REVOKED", "SYSTEM", null, null, null));
        reconcile();
        assertThat(config(suspended).gitlabWebhookId()).isEqualTo(firstId);
        assertThat(references.findByWorkspaceIdAndConnection_Id(workspace(suspended), suspended.getId()))
                .isNotEmpty();
        // Even deleting the wake cannot delete the durable target or prevent the next sweep.
        jdbc.update("DELETE FROM event_publication WHERE serialized_event LIKE ?", eventPattern(suspended));
        unavailable.set(false);
        reconcile();
        assertThat(upstreamHooks).isEmpty();
        assertThat(config(suspended).gitlabWebhookId()).isNull();
        assertThat(output).doesNotContain("cleanup-test-token");
    }

    @Test
    @ExtendWith(OutputCaptureExtension.class)
    void shouldParkARemovalForAnUnreadableTokenAndCompleteTheDeactivation(CapturedOutput output) {
        Connection suspended = unreadableSuspendedConnection();

        listener.onDeactivated(deactivated(suspended));
        dispatcher.on(new ProviderResourceRepairRequested(repairId(suspended)));

        await().atMost(Duration.ofSeconds(20))
                .untilAsserted(() -> assertThat(repairState(suspended)).isEqualTo("NEEDS_AUTHORIZATION"));
        assertThat(config(suspended).gitlabWebhookId()).isEqualTo(firstId);
        assertThat(upstreamHooks).containsKey(firstId);
        verify(provider, never()).listGroupWebhooksWithCredentials(anyString(), anyString(), anyLong());
        verify(provider, never()).deregisterGroupWebhookWithCredentials(anyString(), anyString(), anyLong(), anyLong());
        assertThat(output).doesNotContain("cleanup-test-token");
    }

    @Test
    void shouldKeepAnUnreadableTokenParkedWhenCredentialsAreReplacedButStillUnreadable() {
        Connection suspended = unreadableSuspendedConnection();
        listener.onDeactivated(deactivated(suspended));
        await().atMost(Duration.ofSeconds(20))
                .untilAsserted(() -> assertThat(repairState(suspended)).isEqualTo("NEEDS_AUTHORIZATION"));

        dispatcher.on(replaced(suspended));

        assertThat(repairState(suspended)).isEqualTo("NEEDS_AUTHORIZATION");
        verify(provider, never()).deregisterGroupWebhookWithCredentials(anyString(), anyString(), anyLong(), anyLong());
    }

    @Test
    void shouldRetryAReplacedCredentialWhileThePreviousProviderOperationIsStillRecorded() {
        Connection suspended = unreadableSuspendedConnection();
        listener.onDeactivated(deactivated(suspended));
        await().atMost(Duration.ofSeconds(20))
                .untilAsserted(() -> assertThat(repairState(suspended)).isEqualTo("NEEDS_AUTHORIZATION"));
        UUID repair = repairId(suspended);
        jdbc.update("UPDATE provider_resource_repair SET state = 'CHECKING' WHERE id = ?", repair);
        try {
            assertThatThrownBy(() -> dispatcher.on(replaced(suspended)))
                    .isInstanceOf(TransientDataAccessResourceException.class);
            assertThat(repairState(suspended)).isEqualTo("CHECKING");
        } finally {
            jdbc.update("UPDATE provider_resource_repair SET state = 'NEEDS_AUTHORIZATION' WHERE id = ?", repair);
        }
    }

    private Connection unreadableSuspendedConnection() {
        return connection(IntegrationState.SUSPENDED, firstId, new CredentialBundleConverter(OTHER_KEY));
    }

    private static ConnectionLifecycleEvent.Deactivated deactivated(Connection connection) {
        return new ConnectionLifecycleEvent.Deactivated(
                connection.getId(), workspace(connection), IntegrationKind.GITLAB);
    }

    private static ConnectionCredentialsReplacedEvent replaced(Connection connection) {
        return new ConnectionCredentialsReplacedEvent(
                connection.getId(), workspace(connection), IntegrationKind.GITLAB);
    }

    private UUID repairId(Connection connection) {
        return Objects.requireNonNull(jdbc.queryForObject(
                "SELECT repair_id FROM connection_provider_repair WHERE connection_id = ?",
                UUID.class,
                connection.getId()));
    }

    private @Nullable String repairState(Connection connection) {
        return jdbc.queryForObject(
                "SELECT r.state FROM provider_resource_repair r JOIN connection_provider_repair c ON c.repair_id = r.id"
                        + " WHERE c.connection_id = ?",
                String.class,
                connection.getId());
    }

    private Connection connection(IntegrationState state, @Nullable Long hookId) {
        return connection(state, hookId, converter);
    }

    private Connection connection(IntegrationState state, @Nullable Long hookId, CredentialBundleConverter writer) {
        var workspace = workspaces.save(WorkspaceTestFixtures.activeWorkspace("hook-cleanup-" + UUID.randomUUID()));
        var config = new GitLabConfig("https://gitlab.example", 42L, hookId, Set.of(), null);
        var connection = new Connection(workspace, IntegrationKind.GITLAB, "https://gitlab.example", config);
        ConnectionFixtures.reachState(connection, state);
        connection.setCredentials(new BearerToken("cleanup-test-token", null), writer);
        Connection saved = connections.save(connection);
        if (hookId == null) return saved;
        // A 1.0 registration records the fingerprint of the hook URL that GitLab reports as the hook's ownership.
        String url = hookUrl(saved);
        upstreamHooks.put(hookId, url);
        saved.setConfig(config.withWebhookOwnership(hookId, ProviderResourceAdapter.fingerprint(url), null));
        return connections.save(saved);
    }

    private void reconcile() {
        ScheduledLocks.free(jdbc, GitLabSuspendedWebhookCleanup.class, "reconcile");
        cleanup.reconcile();
        jdbc.update("UPDATE provider_resource_repair SET next_attempt_at = TIMESTAMP '1970-01-01' WHERE id IN "
                + "(SELECT repair_id FROM connection_provider_repair r JOIN connection c ON c.id = r.connection_id "
                + "WHERE c.kind = 'GITLAB' AND c.config ->> 'serverUrl' = 'https://gitlab.example')");
        ScheduledLocks.free(jdbc, ProviderResourceRepairDispatcher.class, "reconcile");
        dispatcher.reconcile();
    }

    @AfterEach
    void resetProvider() {
        reset(provider);
    }

    private String hookUrl(Connection connection) {
        return urls.originUri("/webhooks/gitlab/connections/{id}/old-key/old-route", connection.getId())
                .toString();
    }

    private void state(Connection connection, IntegrationState next) {
        transactions.executeWithoutResult(status -> {
            connections.acquireLifecycleLock(connection.getId(), workspace(connection));
            Connection current = current(connection);
            ConnectionFixtures.reachState(current, next);
            connections.saveAndFlush(current);
        });
    }

    private static long workspace(Connection connection) {
        return connection.getWorkspace().getId();
    }

    private Connection current(Connection connection) {
        return connections
                .findByIdAndWorkspaceId(connection.getId(), workspace(connection))
                .orElseThrow();
    }

    private GitLabConfig config(Connection connection) {
        return (GitLabConfig) current(connection).getConfig();
    }

    private static String eventPattern(Connection connection) {
        return "%\"connectionId\":" + connection.getId() + ",%";
    }
}
