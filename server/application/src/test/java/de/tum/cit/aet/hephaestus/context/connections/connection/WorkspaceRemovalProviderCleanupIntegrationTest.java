package de.tum.cit.aet.hephaestus.context.connections.connection;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.reset;
import static org.mockito.Mockito.when;

import de.tum.cit.aet.hephaestus.accounts.identities.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.context.connections.cleanup.ProviderResourceCleanupDispatcher;
import de.tum.cit.aet.hephaestus.context.connections.cleanup.ProviderResourceCleanupRequested;
import de.tum.cit.aet.hephaestus.context.connections.connection.encryption.CredentialBundleConverter;
import de.tum.cit.aet.hephaestus.context.connections.contract.ProviderWriteGuard;
import de.tum.cit.aet.hephaestus.context.connections.integrations.ConnectionConfig.TokenMetadata;
import de.tum.cit.aet.hephaestus.context.connections.integrations.CredentialBundle.BearerToken;
import de.tum.cit.aet.hephaestus.context.connections.integrations.ProviderResource;
import de.tum.cit.aet.hephaestus.context.connections.integrations.WebhookSet;
import de.tum.cit.aet.hephaestus.context.connections.integrations.WebhookSet.Hook;
import de.tum.cit.aet.hephaestus.context.integrations.gitlab.connections.client.GitLabWebhookClient;
import de.tum.cit.aet.hephaestus.context.integrations.gitlab.connections.client.GitLabWebhookClient.WebhookInfo;
import de.tum.cit.aet.hephaestus.context.integrations.gitlab.connections.connection.GitLabConfig;
import de.tum.cit.aet.hephaestus.context.integrations.gitlab.connections.credential.GitLabTokenRotationClient;
import de.tum.cit.aet.hephaestus.context.integrations.gitlab.connections.credential.GitLabTokenRotationClient.Credentials;
import de.tum.cit.aet.hephaestus.context.integrations.gitlab.connections.credential.GitLabTokenRotationClient.TokenInfo;
import de.tum.cit.aet.hephaestus.organizations.workspaces.AbstractWorkspaceIntegrationTest;
import de.tum.cit.aet.hephaestus.organizations.workspaces.AccountType;
import de.tum.cit.aet.hephaestus.organizations.workspaces.Workspace;
import de.tum.cit.aet.hephaestus.organizations.workspaces.WorkspaceLifecycleService;
import de.tum.cit.aet.hephaestus.organizations.workspaces.context.WorkspaceContext;
import de.tum.cit.aet.hephaestus.organizations.workspaces.contract.WorkspaceProviderResourceCleanup;
import de.tum.cit.aet.hephaestus.platform.security.PublicApiUrls;
import de.tum.cit.aet.hephaestus.platform.tenancy.OrganizationJobs;
import de.tum.cit.aet.hephaestus.testconfig.FixtureSql;
import de.tum.cit.aet.hephaestus.testconfig.PublicAddressRows;
import de.tum.cit.aet.hephaestus.testconfig.RestoreRows;
import de.tum.cit.aet.hephaestus.testconfig.UnboundEntryPoint;
import java.io.IOException;
import java.net.URI;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.atomic.AtomicInteger;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpMethod;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.web.reactive.function.client.WebClientRequestException;

/** The owner's workspace removal removes the GitLab webhooks it registered, with GitLab's webhook API faked in memory. */
class WorkspaceRemovalProviderCleanupIntegrationTest extends AbstractWorkspaceIntegrationTest {
    private static final String ORIGIN = "https://gitlab.example.test";

    /** The shared test double of the base context: no new context for this class. */
    @Autowired
    private GitLabWebhookClient gitLabWebhookClient;

    @Autowired
    private GitLabTokenRotationClient tokens;

    @Autowired
    private WorkspaceLifecycleService lifecycle;

    @Autowired
    private ConnectionRepository connections;

    @Autowired
    private CredentialBundleConverter converter;

    @Autowired
    private ConnectionWebhooks webhooks;

    @Autowired
    @FixtureSql.Rows
    private JdbcTemplate jdbc;

    @Autowired
    @FixtureSql.Rows
    private JdbcTemplate fixtureRows;

    @Autowired
    private WorkspaceProviderResourceCleanup providerResourceCleanup;

    @Autowired
    private PublicApiUrls urls;

    @Autowired
    private ProviderResourceCleanupDispatcher dispatcher;

    /** GitLab's webhooks by project, each a map from webhook id to URL. */
    private final Map<Long, Map<Long, String>> gitlab = new ConcurrentHashMap<>();

    @AfterEach
    void forgetGitLab() {
        reset(gitLabWebhookClient, tokens);
    }

    @BeforeEach
    void fakeGitLab() {
        connections = fixtureSql.asWorkspaceCaller(connections);
        webhooks = fixtureSql.asWorkspaceCaller(webhooks);
        providerResourceCleanup = fixtureSql.asWorkspaceCaller(providerResourceCleanup);
        PublicAddressRows.belongTo(jdbc, urls);
        when(gitLabWebhookClient.listProjectWebhooksWithCredentials(anyString(), anyString(), anyLong()))
                .thenAnswer(call -> gitlab.getOrDefault((long) call.getArgument(2), Map.of()).entrySet().stream()
                        .map(hook -> new WebhookInfo(hook.getKey(), hook.getValue()))
                        .toList());
        when(gitLabWebhookClient.deregisterProjectWebhookWithCredentials(
                        anyString(), anyString(), anyLong(), anyLong(), any()))
                .thenAnswer(call -> {
                    call.getArgument(4, ProviderWriteGuard.class).requireAllowed("gitlab.webhook.delete");
                    Map<Long, String> listed = gitlab.get((long) call.getArgument(2));
                    return listed != null && listed.remove((long) call.getArgument(3)) != null;
                });
    }

    @Test
    void shouldRemoveEveryProjectHookAtGitLabWhenTheOwnerRemovesTheWorkspace() {
        Workspace workspace = workspace();
        long first = projectId();
        long second = projectId();
        Connection connection = gitLabConnection(workspace, Map.of(first, 11L, second, 12L));

        purge(workspace);

        await().atMost(Duration.ofSeconds(10))
                .untilAsserted(() -> assertThat(gitlab.get(first)).isEmpty());
        await().atMost(Duration.ofSeconds(10))
                .untilAsserted(() -> assertThat(gitlab.get(second)).isEmpty());
        await().atMost(Duration.ofSeconds(10))
                .untilAsserted(() -> assertThat(openRemovals(connection)).isEmpty());
        assertThat(credentialKept(connection))
                .as("the purge releases the credential")
                .isFalse();
        assertThat(state(workspace)).isEqualTo("PURGED");
    }

    /** A wake of the token that comes while GitLab still works on the webhook revokes nothing yet. */
    @UnboundEntryPoint
    @Test
    void shouldRevokeAGroupAccessTokenBeforeTheOwnersRemovalErasesIt() {
        // The restore hold would hold the revocation.
        RestoreRows.turnOff(fixtureSql);
        Workspace workspace = workspace();
        long project = projectId();
        // Its own server: a token of another test that nobody can read would count as a second holder.
        var config = new GitLabConfig(
                "https://gitlab-removal-token.example.test", projectId(), new TokenMetadata(null, Instant.EPOCH, true));
        Connection connection = gitLabConnection(workspace, config, Map.of(project, 15L), ConnectionState.ACTIVE);
        List<String> revoked = new CopyOnWriteArrayList<>();
        List<String> revokedBeforeTheWebhook = new CopyOnWriteArrayList<>();
        // With when(...), this call would run the answer of the setup without its arguments.
        doAnswer(call -> {
                    call.getArgument(4, ProviderWriteGuard.class).requireAllowed("gitlab.webhook.delete");
                    dispatcher.on(new ProviderResourceCleanupRequested(tokenRemoval(connection)));
                    revokedBeforeTheWebhook.addAll(revoked);
                    return Objects.requireNonNull(gitlab.get(project)).remove(15L) != null;
                })
                .when(gitLabWebhookClient)
                .deregisterProjectWebhookWithCredentials(anyString(), anyString(), anyLong(), anyLong(), any());
        when(tokens.probe(any())).thenReturn(new TokenInfo(1L, 2L, null));
        when(tokens.revokeToken(any(), any())).thenAnswer(call -> {
            call.getArgument(1, ProviderWriteGuard.class).requireAllowed("gitlab.token.revoke");
            revoked.add(call.getArgument(0, Credentials.class).token());
            return true;
        });

        // The owner asks for the removal in a request. Only the wake of the token starts without a caller.
        purge(workspace);

        assertThat(gitlab.get(project)).isEmpty();
        assertThat(revokedBeforeTheWebhook).isEmpty();
        assertThat(revoked).containsExactly("removal-token-" + workspace.getId());
        assertThat(credentialKept(connection)).isFalse();
    }

    @Test
    void shouldRecordEachHookThatGitLabDidNotConfirmRemovedAndStillPurge() {
        when(gitLabWebhookClient.listProjectWebhooksWithCredentials(anyString(), anyString(), anyLong()))
                .thenThrow(new WebClientRequestException(
                        new IOException("GitLab is unreachable"),
                        HttpMethod.GET,
                        URI.create("https://gitlab.example.test"),
                        HttpHeaders.EMPTY));
        Workspace workspace = workspace();
        long project = projectId();
        Connection connection = gitLabConnection(workspace, Map.of(project, 21L));

        purge(workspace);

        assertThat(gitlab.get(project)).as("the webhook is still at GitLab").containsKey(21L);
        // The removal that a listener claimed first can still be finishing its call.
        await().atMost(Duration.ofSeconds(10))
                .untilAsserted(() -> assertThat(openRemovals(connection))
                        .as("its removal stays recorded for an instance admin, never dropped silently")
                        .containsExactly("AWAITING_CONFIRMATION"));
        assertThat(credentialKept(connection)).isFalse();
        assertThat(state(workspace)).isEqualTo("PURGED");
    }

    @Test
    void shouldDisconnectAgainAConnectionThatWasReconnectedAfterARemovalThatDidNotFinish() {
        Workspace workspace = workspace();
        Connection connection = gitLabConnection(workspace, Map.of(projectId(), 31L));
        // A removal disconnected the connection, then its purge did not run, and an admin reconnected it.
        providerResourceCleanup.removeBeforePurge(workspace.getId(), () -> true);
        fixtureSql.transactionsOf(workspace.getId()).executeWithoutResult(status -> {
            Connection reconnected = connections
                    .findByIdAndWorkspaceId(Objects.requireNonNull(connection.getId()), workspace.getId())
                    .orElseThrow();
            ConnectionFixtures.reachState(reconnected, ConnectionState.ACTIVE);
            reconnected.setCredentials(new BearerToken("reconnected-token", null), converter);
            connections.saveAndFlush(reconnected);
        });

        purge(workspace);

        assertThat(state(workspace)).isEqualTo("PURGED");
        assertThat(fixtureRows.queryForObject(
                        "SELECT state FROM connection WHERE workspace_id = ? AND id = ?",
                        String.class,
                        workspace.getId(),
                        connection.getId()))
                .isEqualTo("DISCONNECTED");
        assertThat(credentialKept(connection))
                .as("a purged workspace keeps no credential")
                .isFalse();
    }

    @Test
    void shouldKeepTheConnectionsThatTheRemovalHasNotReachedWhenItsReasonEnds() {
        Workspace workspace = workspace();
        long firstProject = projectId();
        long secondProject = projectId();
        Connection first = gitLabConnection(workspace, Map.of(firstProject, 41L));
        // A workspace has one active source connection. An earlier one can still wait for its removal at GitLab.
        Connection second = gitLabConnection(workspace, Map.of(secondProject, 42L), ConnectionState.DISCONNECTED);
        var asked = new AtomicInteger();

        // The reason holds for the first connection the removal reaches, and then ends, as a reopening ends it.
        providerResourceCleanup.removeBeforePurge(workspace.getId(), () -> asked.getAndIncrement() == 0);

        assertThat(asked).hasValue(2);
        boolean firstKept = !"DISCONNECTED".equals(stateOf(first));
        assertThat(stateOf(firstKept ? second : first)).isEqualTo("DISCONNECTED");
        assertThat(stateOf(firstKept ? first : second)).isEqualTo(firstKept ? "ACTIVE" : "DISCONNECTED");
        Connection kept = firstKept ? first : second;
        long keptProject = firstKept ? firstProject : secondProject;
        assertThat(credentialKept(kept)).isTrue();
        assertThat(gitlab.get(keptProject)).as("its webhook stays at GitLab").isNotEmpty();
        assertThat(openRemovals(kept)).isEmpty();
        assertThat(state(workspace)).isEqualTo("ACTIVE");
    }

    /** The request of the owner has the workspace of its address. */
    private void purge(Workspace workspace) {
        fixtureSql
                .first()
                .bind()
                .run(() -> OrganizationJobs.workspace(workspace.getId())
                        .run(() -> lifecycle.purgeWorkspace(
                                WorkspaceContext.fromWorkspace(workspace, Set.of(), null), ownerOf(workspace))));
    }

    private String stateOf(Connection connection) {
        return Objects.requireNonNull(fixtureRows.queryForObject(
                "SELECT state FROM connection WHERE workspace_id = ? AND id = ?",
                String.class,
                connection.getWorkspaceId(),
                connection.getId()));
    }

    private Workspace workspace() {
        String suffix = UUID.randomUUID().toString().substring(0, 8);
        var owner = persistUser("removal-owner-" + suffix);
        return createWorkspace(
                "removal-hooks-" + suffix, "Removal webhooks", "removal-org-" + suffix, AccountType.ORG, owner);
    }

    /** A webhook at the address of this server: Hephaestus removes no other. */
    private String hookUrl() {
        return urls.originUri("/webhooks/gitlab/connections/1/key/route") + "?hephaestus_resource=marker";
    }

    private String ownershipHash() {
        return ProviderResource.fingerprint(hookUrl());
    }

    private static long projectId() {
        return Math.floorMod(UUID.randomUUID().getMostSignificantBits(), 1_000_000_000L) + 1;
    }

    private Connection gitLabConnection(Workspace workspace, Map<Long, Long> webhooks) {
        return gitLabConnection(workspace, webhooks, ConnectionState.ACTIVE);
    }

    private Connection gitLabConnection(Workspace workspace, Map<Long, Long> projectHooks, ConnectionState state) {
        return gitLabConnection(workspace, new GitLabConfig(ORIGIN, projectId(), null), projectHooks, state);
    }

    private Connection gitLabConnection(
            Workspace workspace, GitLabConfig config, Map<Long, Long> projectHooks, ConnectionState state) {
        List<Hook> stored = new ArrayList<>();
        for (var hook : projectHooks.entrySet()) {
            stored.add(new Hook(UUID.randomUUID(), hook.getKey(), Long.toString(hook.getValue()), ownershipHash()));
            gitlab.computeIfAbsent(hook.getKey(), ignored -> new ConcurrentHashMap<>())
                    .put(hook.getValue(), hookUrl());
        }
        return Objects.requireNonNull(fixtureSql
                .transactionsOf(workspace.getId())
                .execute(status -> {
                    Connection connection = new Connection(workspace.getId(), IntegrationKind.GITLAB, config);

                    connection.setCredentials(new BearerToken("removal-token-" + workspace.getId(), null), converter);
                    ConnectionFixtures.reachState(connection, state);
                    if (state == ConnectionState.DISCONNECTED) connection.requestProviderResourceCleanup(Instant.now());
                    connection = connections.saveAndFlush(connection);
                    webhooks.replace(
                            connection, WebhookSet.NONE, ConnectionWebhookFixtures.projects(UUID.randomUUID(), stored));
                    return connection;
                }));
    }

    private UUID tokenRemoval(Connection connection) {
        return Objects.requireNonNull(fixtureRows.queryForObject(
                "SELECT r.id FROM provider_resource_operation r JOIN provider_resource_operation_owner c ON c.operation_id = r.id"
                        + " WHERE c.workspace_id = ? AND c.connection_id = ? AND r.resource_type = 'BOT_TOKEN'",
                UUID.class,
                connection.getWorkspaceId(),
                connection.getId()));
    }

    private List<@Nullable String> openRemovals(Connection connection) {
        return fixtureRows.queryForList(
                "SELECT r.state FROM provider_resource_operation r JOIN provider_resource_operation_owner c ON c.operation_id = r.id"
                        + " WHERE c.workspace_id = ? AND c.connection_id = ?",
                String.class,
                connection.getWorkspaceId(),
                connection.getId());
    }

    private boolean credentialKept(Connection connection) {
        return Boolean.TRUE.equals(fixtureRows.queryForObject(
                "SELECT credentials_encrypted IS NOT NULL FROM connection WHERE workspace_id = ? AND id = ?",
                Boolean.class,
                connection.getWorkspaceId(),
                connection.getId()));
    }

    private String state(Workspace workspace) {
        return Objects.requireNonNull(fixtureRows.queryForObject(
                "SELECT status FROM workspace WHERE id = ?", String.class, workspace.getId()));
    }
}
