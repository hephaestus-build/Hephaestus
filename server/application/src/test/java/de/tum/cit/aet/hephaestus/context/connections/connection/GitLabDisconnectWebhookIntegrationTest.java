package de.tum.cit.aet.hephaestus.context.connections.connection;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.reset;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import de.tum.cit.aet.hephaestus.accounts.identities.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.context.connections.connection.ConnectionLifecycle.Cause;
import de.tum.cit.aet.hephaestus.context.connections.connection.encryption.CredentialBundleConverter;
import de.tum.cit.aet.hephaestus.context.connections.contract.ProviderWriteGuard;
import de.tum.cit.aet.hephaestus.context.connections.integrations.ConnectionConfig.TokenMetadata;
import de.tum.cit.aet.hephaestus.context.connections.integrations.ConnectionStrategy;
import de.tum.cit.aet.hephaestus.context.connections.integrations.CredentialBundle.BearerToken;
import de.tum.cit.aet.hephaestus.context.connections.integrations.ProviderResource;
import de.tum.cit.aet.hephaestus.context.integrations.gitlab.connections.connection.GitLabConfig;
import de.tum.cit.aet.hephaestus.context.integrations.gitlab.connections.credential.GitLabTokenRotationClient;
import de.tum.cit.aet.hephaestus.context.integrations.gitlab.connections.credential.GitLabTokenRotationClient.TokenInfo;
import de.tum.cit.aet.hephaestus.context.integrations.gitlab.sync.webhooks.ingress.GitLabWebhookClient;
import de.tum.cit.aet.hephaestus.context.integrations.gitlab.sync.webhooks.ingress.GitLabWebhookClient.WebhookInfo;
import de.tum.cit.aet.hephaestus.organizations.workspaces.WorkspaceRepository;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.RestoredDisconnects;
import de.tum.cit.aet.hephaestus.platform.security.PublicApiUrls;
import de.tum.cit.aet.hephaestus.platform.tenancy.OrganizationJobs;
import de.tum.cit.aet.hephaestus.testconfig.BaseIntegrationTest;
import de.tum.cit.aet.hephaestus.testconfig.FixtureSql;
import de.tum.cit.aet.hephaestus.testconfig.PublicAddressRows;
import de.tum.cit.aet.hephaestus.testconfig.RestoreRows;
import de.tum.cit.aet.hephaestus.testconfig.UnboundEntryPoint;
import de.tum.cit.aet.hephaestus.testconfig.WorkspaceTestFixtures;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CopyOnWriteArrayList;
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

/** The admin's disconnect removes the group webhook at GitLab, with GitLab's webhook API faked in memory. */
class GitLabDisconnectWebhookIntegrationTest extends BaseIntegrationTest {
    private static final String ORIGIN = "https://gitlab.example.test";
    private static final String TOKEN = "disconnect-test-token";
    private static final Duration PATIENCE = Duration.ofSeconds(20);

    @Autowired
    private GitLabWebhookClient provider;

    @Autowired
    private GitLabTokenRotationClient tokens;

    @Autowired
    private ConnectionLifecycle connectionLifecycle;

    @Autowired
    private RestoredDisconnects restored;

    @Autowired
    private ConnectionRepository connections;

    @Autowired
    private ConnectionWebhooks webhooks;

    @Autowired
    private TransactionTemplate transactions;

    @Autowired
    private WorkspaceRepository workspaces;

    @Autowired
    private CredentialBundleConverter converter;

    @Autowired
    private ConnectionProviderResourceCleanup removals;

    @Autowired
    @FixtureSql.Rows
    private JdbcTemplate jdbc;

    @Autowired
    @FixtureSql.Rows
    private JdbcTemplate fixtureRows;

    @Autowired
    private PublicApiUrls urls;

    /** GitLab's group webhooks, each a map from webhook id to URL. */
    private final Map<Long, Map<Long, String>> gitlab = new ConcurrentHashMap<>();

    @Autowired
    private PublicApiUrls publicApiUrls;

    private boolean restoreHoldBefore;

    @BeforeEach
    void rememberRestoreHold() {
        PublicAddressRows.belongTo(jdbc, publicApiUrls);
        restoreHoldBefore = RestoreRows.isOn(fixtureSql);
    }

    @BeforeEach
    void fakeGitLab() {
        when(provider.listGroupWebhooksWithCredentials(anyString(), anyString(), anyLong()))
                .thenAnswer(call -> gitlab.getOrDefault((long) call.getArgument(2), Map.of()).entrySet().stream()
                        .map(hook -> new WebhookInfo(hook.getKey(), hook.getValue()))
                        .toList());
        // With when(...), a second call of this method would run the first answer without its arguments.
        doAnswer(call -> {
                    call.getArgument(4, ProviderWriteGuard.class).requireAllowed("gitlab.webhook.delete");
                    Map<Long, String> webhooks = gitlab.get((long) call.getArgument(2));
                    return webhooks != null && webhooks.remove((long) call.getArgument(3)) != null;
                })
                .when(provider)
                .deregisterGroupWebhookWithCredentials(anyString(), anyString(), anyLong(), anyLong(), any());
    }

    @AfterEach
    void forgetGitLab() {
        reset(provider, tokens);
        // It is a setting of the whole instance, and this class leaves its rows to the next one.
        setRestoreHold(restoreHoldBefore);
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
                .untilAsserted(() -> assertThat(operationStates(connection))
                        .as("the removal is closed once GitLab confirmed it")
                        .isEmpty());
        assertThat(current(connection).getState()).isEqualTo(ConnectionState.DISCONNECTED);
        assertThat(stored(connection)).isEmpty();
        assertThat(gitlab.get(otherGroup)).containsKey(12L);
        assertThat(stored(other)).containsExactly("12");
    }

    @Test
    void shouldRevokeAGroupAccessTokenOnceItsWebhookIsGone() {
        // The restore hold blocks the revocation, and a row that a test adds has it on.
        setRestoreHold(false);
        long group = id();
        // Its own server: a token of another test that nobody can read would count as a second holder.
        var config = new GitLabConfig(
                "https://gitlab-disconnect-token.example.test", group, new TokenMetadata(null, Instant.EPOCH, true));
        Connection connection = connected(config, 13L, converter);
        when(tokens.probe(any())).thenReturn(new TokenInfo(1L, 2L, null));
        List<@Nullable Map<Long, String>> webhooksAtRevocation = new CopyOnWriteArrayList<>();
        when(tokens.revokeToken(any(), any())).thenAnswer(call -> {
            call.getArgument(1, ProviderWriteGuard.class).requireAllowed("gitlab.token.revoke");
            webhooksAtRevocation.add(Map.copyOf(Objects.requireNonNull(gitlab.get(group))));
            return true;
        });

        disconnect(connection);

        await().atMost(PATIENCE)
                .untilAsserted(() -> assertThat(operationStates(connection)).isEmpty());
        assertThat(webhooksAtRevocation).containsExactly(Map.of());
    }

    @UnboundEntryPoint
    @Test
    void shouldForgetTheHookAtOnceAndRemoveItWhenGitLabAcceptsTheTokenAgain() {
        long group = id();
        Connection connection = connected(group, 31L, converter);
        doThrow(WebClientResponseException.create(401, "Unauthorized", HttpHeaders.EMPTY, new byte[0], null))
                .when(provider)
                .listGroupWebhooksWithCredentials(anyString(), anyString(), eq(group));

        disconnect(connection);
        await().atMost(PATIENCE)
                .untilAsserted(() -> assertThat(operationStates(connection)).containsExactly("NEEDS_AUTHORIZATION"));
        assertThat(stored(connection))
                .as("the removal has the identity of the webhook")
                .isEmpty();
        assertThat(gitlab.get(group)).containsKey(31L);

        fakeGitLab();
        replaceToken(connection);

        await().atMost(PATIENCE)
                .untilAsserted(() -> assertThat(operationStates(connection)).isEmpty());
        assertThat(gitlab.get(group)).isEmpty();
    }

    @UnboundEntryPoint
    @Test
    @ExtendWith(OutputCaptureExtension.class)
    void shouldDisconnectAndKeepTheRemovalOpenWhenTheStoredTokenIsUnreadable(CapturedOutput output) {
        long group = id();
        Connection connection =
                connected(group, 21L, new CredentialBundleConverter("fedcba9876543210fedcba9876543210"));

        disconnect(connection);

        assertThat(current(connection).getState()).isEqualTo(ConnectionState.DISCONNECTED);
        await().atMost(PATIENCE)
                .untilAsserted(() -> assertThat(operationStates(connection)).containsExactly("NEEDS_AUTHORIZATION"));
        long attempts = attempts(connection);

        replaceToken(connection);

        await().atMost(PATIENCE).untilAsserted(() -> {
            assertThat(attempts(connection)).isGreaterThan(attempts);
            assertThat(operationStates(connection))
                    .as("a token that is still unreadable authorizes nothing")
                    .containsExactly("NEEDS_AUTHORIZATION");
        });
        assertThat(gitlab.get(group)).containsKey(21L);
        verify(provider, never())
                .deregisterGroupWebhookWithCredentials(anyString(), anyString(), anyLong(), anyLong(), any());
        assertThat(output).doesNotContain(TOKEN);
    }

    /** A backup from before the disconnect holds the token and the webhook that the disconnect removed. */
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
        assertThat(operationStates(removedAtProvider)).isEmpty();
        await().atMost(PATIENCE)
                .untilAsserted(() -> assertThat(gitlab.get(group)).isEmpty());
        await().atMost(PATIENCE)
                .untilAsserted(() -> assertThat(operationStates(disconnected))
                        .as("the removal is closed once GitLab confirmed it")
                        .isEmpty());
        assertThat(gitlab.get(otherGroup)).containsKey(32L);
    }

    private void setRestoreHold(boolean engaged) {
        RestoreRows.set(fixtureSql, engaged);
    }

    private void disconnect(Connection connection) {
        var ending = current(connection);
        fixtureSql
                .first()
                .bind()
                .run(() -> connectionLifecycle.disconnect(
                        ending,
                        Cause.byAccount(
                                "DISCONNECT", "ADMIN", null, UUID.randomUUID().toString(), null),
                        mock(ConnectionStrategy.class)));
    }

    private Connection connected(long group, long hook, CredentialBundleConverter writer) {
        return connected(new GitLabConfig(ORIGIN, group, null), hook, writer);
    }

    private Connection connected(GitLabConfig config, long hook, CredentialBundleConverter writer) {
        return fixtureSql.first().bind().call(() -> connect(config, hook, writer));
    }

    private Connection connect(GitLabConfig config, long hook, CredentialBundleConverter writer) {
        var workspace = workspaces.save(WorkspaceTestFixtures.activeWorkspace(
                "group-hook-" + UUID.randomUUID().toString().substring(0, 8)));
        var connection = new Connection(workspace.getId(), IntegrationKind.GITLAB, config);
        ConnectionFixtures.reachState(connection, ConnectionState.ACTIVE);
        connection.setCredentials(new BearerToken(TOKEN + "-" + workspace.getId(), null), writer);
        gitlab.put(config.gitlabGroupId(), new ConcurrentHashMap<>(Map.of(hook, hookUrl())));
        var saved = connections.saveAndFlush(connection);
        ConnectionWebhookFixtures.store(
                transactions,
                connections,
                webhooks,
                saved.getWorkspaceId(),
                saved.getId(),
                ConnectionWebhookFixtures.groupHook(hook, ownershipHash()));
        return saved;
    }

    private List<String> stored(Connection connection) {
        return ConnectionWebhookFixtures.nativeIds(
                fixtureSql.first().bind().call(() -> webhooks.find(connection.getWorkspaceId(), connection.getId())));
    }

    /** A webhook at the address of this server: Hephaestus removes no other. */
    private String hookUrl() {
        return urls.originUri("/webhooks/gitlab/connections/1/key/route") + "?hephaestus_resource=marker";
    }

    private String ownershipHash() {
        return ProviderResource.fingerprint(hookUrl());
    }

    private static long id() {
        return Math.floorMod(UUID.randomUUID().getMostSignificantBits(), 1_000_000_000L) + 1;
    }

    private Connection current(Connection connection) {
        return fixtureSql
                .first()
                .bind()
                .call(() -> connections.findByIdAndWorkspaceId(connection.getId(), connection.getWorkspaceId()))
                .orElseThrow();
    }

    /** The event reaches its listener in the organization and the workspace of its publisher. */
    private void replaceToken(Connection connection) {
        fixtureSql
                .first()
                .bind()
                .run(() -> OrganizationJobs.workspace(connection.getWorkspaceId())
                        .run(() -> removals.on(new ConnectionCredentialsReplacedEvent(
                                connection.getId(), connection.getWorkspaceId(), IntegrationKind.GITLAB, null, null))));
    }

    private long attempts(Connection connection) {
        return Objects.requireNonNull(fixtureRows.queryForObject(
                "SELECT sum(r.attempt_epoch) FROM provider_resource_operation r JOIN provider_resource_operation_owner c ON c.operation_id = r.id"
                        + " WHERE c.workspace_id = ? AND c.connection_id = ?",
                Long.class,
                connection.getWorkspaceId(),
                connection.getId()));
    }

    private List<@Nullable String> operationStates(Connection connection) {
        return fixtureRows.queryForList(
                "SELECT r.state FROM provider_resource_operation r JOIN provider_resource_operation_owner c ON c.operation_id = r.id"
                        + " WHERE c.workspace_id = ? AND c.connection_id = ?",
                String.class,
                connection.getWorkspaceId(),
                connection.getId());
    }
}
