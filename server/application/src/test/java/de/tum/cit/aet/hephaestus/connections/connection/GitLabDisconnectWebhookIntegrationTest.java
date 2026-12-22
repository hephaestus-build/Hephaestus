package de.tum.cit.aet.hephaestus.connections.connection;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.reset;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import de.tum.cit.aet.hephaestus.accounts.identity.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.RestoredDisconnects;
import de.tum.cit.aet.hephaestus.connections.api.ApiCredentialProvider.BearerToken;
import de.tum.cit.aet.hephaestus.connections.api.ConnectionCredentialsReplacedEvent;
import de.tum.cit.aet.hephaestus.connections.api.IntegrationState;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionLifecycle.Cause;
import de.tum.cit.aet.hephaestus.connections.provider.ConnectionStrategy;
import de.tum.cit.aet.hephaestus.connections.provider.ProviderResourceAdapter;
import de.tum.cit.aet.hephaestus.connections.repair.ProviderResourceRepairDispatcher;
import de.tum.cit.aet.hephaestus.connections.scm.gitlab.GitLabWebhookClient;
import de.tum.cit.aet.hephaestus.connections.scm.gitlab.GitLabWebhookClient.WebhookInfo;
import de.tum.cit.aet.hephaestus.connections.scm.gitlab.connect.GitLabConfig;
import de.tum.cit.aet.hephaestus.platform.web.PublicApiUrls;
import de.tum.cit.aet.hephaestus.testconfig.BaseIntegrationTest;
import de.tum.cit.aet.hephaestus.testconfig.PublicAddressRows;
import de.tum.cit.aet.hephaestus.testconfig.WorkspaceTestFixtures;
import de.tum.cit.aet.hephaestus.workspaces.WorkspaceRepository;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.http.HttpHeaders;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.web.reactive.function.client.WebClientResponseException;

/** The admin's disconnect removes the group hook at GitLab, with GitLab's hook API faked in memory. */
class GitLabDisconnectWebhookIntegrationTest extends BaseIntegrationTest {
    private static final String ORIGIN = "https://gitlab.example.test";
    private static final String TOKEN = "disconnect-test-token";
    private static final Duration PATIENCE = Duration.ofSeconds(20);

    @Autowired
    private GitLabWebhookClient provider;

    @Autowired
    private ConnectionLifecycle connectionLifecycle;

    @Autowired
    private RestoredDisconnects restored;

    @Autowired
    private ConnectionRepository connections;

    @Autowired
    private ConnectionHooks hooks;

    @Autowired
    private TransactionTemplate transactions;

    @Autowired
    private WorkspaceRepository workspaces;

    @Autowired
    private CredentialBundleConverter converter;

    @Autowired
    private ProviderResourceRepairDispatcher dispatcher;

    @Autowired
    private JdbcTemplate jdbc;

    @Autowired
    private PublicApiUrls urls;

    /** GitLab's group hooks, each a map from hook id to URL. */
    private final Map<Long, Map<Long, String>> gitlab = new ConcurrentHashMap<>();

    @Autowired
    private PublicApiUrls publicApiUrls;

    @BeforeEach
    void fakeGitLab() {
        PublicAddressRows.belongTo(jdbc, publicApiUrls);
        when(provider.listGroupWebhooksWithCredentials(anyString(), anyString(), anyLong()))
                .thenAnswer(call -> gitlab.getOrDefault((long) call.getArgument(2), Map.of()).entrySet().stream()
                        .map(hook -> new WebhookInfo(hook.getKey(), hook.getValue()))
                        .toList());
        when(provider.deregisterGroupWebhookWithCredentials(anyString(), anyString(), anyLong(), anyLong()))
                .thenAnswer(call -> {
                    Map<Long, String> hooks = gitlab.get((long) call.getArgument(2));
                    return hooks != null && hooks.remove((long) call.getArgument(3)) != null;
                });
    }

    @AfterEach
    void forgetGitLab() {
        reset(provider);
    }

    @Test
    void shouldRemoveTheGroupHookOfTheDisconnectedWorkspaceOnly() {
        long group = id();
        long otherGroup = id();
        Connection connection = connected(group, 11L, converter);
        Connection other = connected(otherGroup, 12L, converter);

        disconnect(connection);

        await().atMost(PATIENCE)
                .untilAsserted(() -> assertThat(gitlab.get(group)).isEmpty());
        await().atMost(PATIENCE)
                .untilAsserted(() -> assertThat(repairStates(connection))
                        .as("the removal is closed once GitLab confirmed it")
                        .isEmpty());
        assertThat(current(connection).getState()).isEqualTo(IntegrationState.UNINSTALLED);
        assertThat(stored(connection)).isEmpty();
        assertThat(gitlab.get(otherGroup)).containsKey(12L);
        assertThat(stored(other)).containsExactly("12");
    }

    @Test
    void shouldKeepTheStoredHookWhileGitLabRefusesTheTokenAndForgetItAfterTheRemoval() {
        long group = id();
        Connection connection = connected(group, 31L, converter);
        doThrow(WebClientResponseException.create(401, "Unauthorized", HttpHeaders.EMPTY, new byte[0], null))
                .when(provider)
                .listGroupWebhooksWithCredentials(anyString(), anyString(), eq(group));

        disconnect(connection);
        await().atMost(PATIENCE)
                .untilAsserted(() -> assertThat(repairStates(connection)).containsExactly("NEEDS_AUTHORIZATION"));
        assertThat(stored(connection)).containsExactly("31");
        assertThat(gitlab.get(group)).containsKey(31L);

        fakeGitLab();
        dispatcher.on(new ConnectionCredentialsReplacedEvent(
                connection.getId(), connection.getWorkspaceId(), IntegrationKind.GITLAB));

        assertThat(gitlab.get(group)).isEmpty();
        assertThat(repairStates(connection)).isEmpty();
        assertThat(stored(connection)).isEmpty();
    }

    @Test
    @ExtendWith(OutputCaptureExtension.class)
    void shouldDisconnectAndKeepTheRemovalOpenWhenTheStoredTokenIsUnreadable(CapturedOutput output) {
        long group = id();
        Connection connection =
                connected(group, 21L, new CredentialBundleConverter("fedcba9876543210fedcba9876543210"));

        disconnect(connection);

        assertThat(current(connection).getState()).isEqualTo(IntegrationState.UNINSTALLED);
        await().atMost(PATIENCE)
                .untilAsserted(() -> assertThat(repairStates(connection)).containsExactly("NEEDS_AUTHORIZATION"));

        dispatcher.on(new ConnectionCredentialsReplacedEvent(
                connection.getId(), connection.getWorkspaceId(), IntegrationKind.GITLAB));

        assertThat(repairStates(connection))
                .as("a token that is still unreadable authorizes nothing")
                .containsExactly("NEEDS_AUTHORIZATION");
        assertThat(gitlab.get(group)).containsKey(21L);
        verify(provider, never()).deregisterGroupWebhookWithCredentials(anyString(), anyString(), anyLong(), anyLong());
        assertThat(output).doesNotContain(TOKEN);
    }

    /** A backup from before the disconnect holds the token and the hook that the disconnect removed. */
    @Test
    void shouldRemoveTheGroupHookOfAConnectionThatARestoreBroughtBack() {
        long group = id();
        long otherGroup = id();
        Connection disconnected = connected(group, 31L, converter);
        Connection removedAtProvider = connected(otherGroup, 32L, converter);

        assertThat(restored.endAgain(disconnected.getWorkspaceId(), disconnected.getId(), Instant.now(), true))
                .isTrue();
        assertThat(restored.endAgain(
                        removedAtProvider.getWorkspaceId(), removedAtProvider.getId(), Instant.now(), false))
                .isTrue();

        assertThat(current(removedAtProvider).hasCredentials()).isFalse();
        assertThat(repairStates(removedAtProvider)).isEmpty();
        await().atMost(PATIENCE)
                .untilAsserted(() -> assertThat(gitlab.get(group)).isEmpty());
        await().atMost(PATIENCE)
                .untilAsserted(() -> assertThat(repairStates(disconnected))
                        .as("the removal is closed once GitLab confirmed it")
                        .isEmpty());
        assertThat(gitlab.get(otherGroup)).containsKey(32L);
    }

    private void disconnect(Connection connection) {
        connectionLifecycle.disconnect(
                current(connection),
                Cause.byAccount("DISCONNECT", "ADMIN", null, UUID.randomUUID().toString(), null),
                mock(ConnectionStrategy.class));
    }

    private Connection connected(long group, long hook, CredentialBundleConverter writer) {
        var workspace = workspaces.save(WorkspaceTestFixtures.activeWorkspace(
                "group-hook-" + UUID.randomUUID().toString().substring(0, 8)));
        var config = new GitLabConfig(ORIGIN, group, null);
        var connection = new Connection(workspace.getId(), IntegrationKind.GITLAB, Long.toString(group), config);
        ConnectionFixtures.reachState(connection, IntegrationState.ACTIVE);
        connection.setCredentials(new BearerToken(TOKEN, null), writer);
        gitlab.put(group, new ConcurrentHashMap<>(Map.of(hook, hookUrl())));
        var saved = connections.saveAndFlush(connection);
        ConnectionHookFixtures.store(
                transactions,
                connections,
                hooks,
                saved.getWorkspaceId(),
                saved.getId(),
                ConnectionHookFixtures.groupHook(hook, ownershipHash()));
        return saved;
    }

    private List<String> stored(Connection connection) {
        return ConnectionHookFixtures.nativeIds(hooks.find(connection.getWorkspaceId(), connection.getId()));
    }

    /** A hook at the address of this server: Hephaestus removes no other. */
    private String hookUrl() {
        return urls.originUri("/webhooks/gitlab/connections/1/key/route") + "?hephaestus_resource=marker";
    }

    private String ownershipHash() {
        return ProviderResourceAdapter.fingerprint(hookUrl());
    }

    private static long id() {
        return Math.floorMod(UUID.randomUUID().getMostSignificantBits(), 1_000_000_000L) + 1;
    }

    private Connection current(Connection connection) {
        return connections
                .findByIdAndWorkspaceId(connection.getId(), connection.getWorkspaceId())
                .orElseThrow();
    }

    private List<@Nullable String> repairStates(Connection connection) {
        return jdbc.queryForList(
                "SELECT r.state FROM provider_resource_repair r JOIN connection_provider_repair c ON c.repair_id = r.id"
                        + " WHERE c.workspace_id = ? AND c.connection_id = ?",
                String.class,
                connection.getWorkspaceId(),
                connection.getId());
    }
}
