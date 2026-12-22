package de.tum.cit.aet.hephaestus.connections.connection;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.reset;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import de.tum.cit.aet.hephaestus.accounts.identity.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.connections.api.ApiCredentialProvider.BearerToken;
import de.tum.cit.aet.hephaestus.connections.api.ConnectionCredentialsReplacedEvent;
import de.tum.cit.aet.hephaestus.connections.api.IntegrationState;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionLifecycle.TransitionRequest;
import de.tum.cit.aet.hephaestus.connections.provider.ConnectionStrategy;
import de.tum.cit.aet.hephaestus.connections.provider.ProviderResourceAdapter;
import de.tum.cit.aet.hephaestus.connections.repair.ProviderResourceRepairDispatcher;
import de.tum.cit.aet.hephaestus.connections.scm.gitlab.GitLabWebhookClient;
import de.tum.cit.aet.hephaestus.connections.scm.gitlab.GitLabWebhookClient.WebhookInfo;
import de.tum.cit.aet.hephaestus.testconfig.BaseIntegrationTest;
import de.tum.cit.aet.hephaestus.testconfig.WorkspaceTestFixtures;
import de.tum.cit.aet.hephaestus.workspaces.WorkspaceRepository;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.Set;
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
import org.springframework.jdbc.core.JdbcTemplate;

/** The admin's disconnect removes the group hook at GitLab, with GitLab's hook API faked in memory. */
class GitLabDisconnectWebhookIntegrationTest extends BaseIntegrationTest {
    private static final String ORIGIN = "https://gitlab.example.test";
    private static final String MARKER = "marker";
    private static final String URL =
            "https://receiver.example.test/webhooks/gitlab/connections/1/key/route?hephaestus_resource=" + MARKER;
    private static final String HASH = ProviderResourceAdapter.fingerprint(URL);
    private static final String TOKEN = "disconnect-test-token";
    private static final Duration PATIENCE = Duration.ofSeconds(20);

    @Autowired
    private GitLabWebhookClient provider;

    @Autowired
    private ConnectionLifecycle connectionLifecycle;

    @Autowired
    private ConnectionRepository connections;

    @Autowired
    private WorkspaceRepository workspaces;

    @Autowired
    private CredentialBundleConverter converter;

    @Autowired
    private ProviderResourceRepairDispatcher dispatcher;

    @Autowired
    private JdbcTemplate jdbc;

    /** GitLab's group hooks, each a map from hook id to URL. */
    private final Map<Long, Map<Long, String>> gitlab = new ConcurrentHashMap<>();

    @BeforeEach
    void fakeGitLab() {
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
        assertThat(gitlab.get(otherGroup)).containsKey(12L);
        assertThat(((ConnectionConfig.GitLabConfig) current(other).getConfig()).gitlabWebhookId())
                .isEqualTo(12L);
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
                connection.getId(), connection.getWorkspace().getId(), IntegrationKind.GITLAB));

        assertThat(repairStates(connection))
                .as("a token that is still unreadable authorizes nothing")
                .containsExactly("NEEDS_AUTHORIZATION");
        assertThat(gitlab.get(group)).containsKey(21L);
        verify(provider, never()).deregisterGroupWebhookWithCredentials(anyString(), anyString(), anyLong(), anyLong());
        assertThat(output).doesNotContain(TOKEN);
    }

    private void disconnect(Connection connection) {
        connectionLifecycle.disconnect(
                current(connection),
                TransitionRequest.byAccount(
                        IntegrationState.UNINSTALLED,
                        "DISCONNECT",
                        "ADMIN",
                        null,
                        UUID.randomUUID().toString(),
                        null),
                mock(ConnectionStrategy.class));
    }

    private Connection connected(long group, long hook, CredentialBundleConverter writer) {
        var workspace = workspaces.save(WorkspaceTestFixtures.activeWorkspace(
                "group-hook-" + UUID.randomUUID().toString().substring(0, 8)));
        var config = new ConnectionConfig.GitLabConfig(ORIGIN, group, hook, Set.of(), null)
                .withWebhookOwnership(hook, HASH, MARKER);
        var connection = new Connection(workspace, IntegrationKind.GITLAB, Long.toString(group), config);
        ConnectionFixtures.reachState(connection, IntegrationState.ACTIVE);
        connection.setCredentials(new BearerToken(TOKEN, null), writer);
        gitlab.put(group, new ConcurrentHashMap<>(Map.of(hook, URL)));
        return connections.saveAndFlush(connection);
    }

    private static long id() {
        return Math.floorMod(UUID.randomUUID().getMostSignificantBits(), 1_000_000_000L) + 1;
    }

    private Connection current(Connection connection) {
        return connections
                .findByIdAndWorkspaceId(
                        connection.getId(), connection.getWorkspace().getId())
                .orElseThrow();
    }

    private List<@Nullable String> repairStates(Connection connection) {
        return jdbc.queryForList(
                "SELECT r.state FROM provider_resource_repair r JOIN connection_provider_repair c ON c.repair_id = r.id"
                        + " WHERE c.workspace_id = ? AND c.connection_id = ?",
                String.class,
                connection.getWorkspace().getId(),
                connection.getId());
    }
}
