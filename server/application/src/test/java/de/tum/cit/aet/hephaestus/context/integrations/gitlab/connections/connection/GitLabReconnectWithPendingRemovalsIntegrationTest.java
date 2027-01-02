package de.tum.cit.aet.hephaestus.context.integrations.gitlab.connections.connection;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.reset;
import static org.mockito.Mockito.when;

import de.tum.cit.aet.hephaestus.accounts.account.domain.Account;
import de.tum.cit.aet.hephaestus.accounts.account.domain.AccountRepository;
import de.tum.cit.aet.hephaestus.accounts.identities.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.context.connections.cleanup.ProviderResourceCleanupDispatcher;
import de.tum.cit.aet.hephaestus.context.connections.connection.CheckedConnect;
import de.tum.cit.aet.hephaestus.context.connections.connection.Connection;
import de.tum.cit.aet.hephaestus.context.connections.connection.ConnectionAdminService;
import de.tum.cit.aet.hephaestus.context.connections.connection.ConnectionErasures;
import de.tum.cit.aet.hephaestus.context.connections.connection.ConnectionFixtures;
import de.tum.cit.aet.hephaestus.context.connections.connection.ConnectionLifecycle;
import de.tum.cit.aet.hephaestus.context.connections.connection.ConnectionLifecycle.Cause;
import de.tum.cit.aet.hephaestus.context.connections.connection.ConnectionRepository;
import de.tum.cit.aet.hephaestus.context.connections.connection.ConnectionState;
import de.tum.cit.aet.hephaestus.context.connections.connection.ConnectionWebhookFixtures;
import de.tum.cit.aet.hephaestus.context.connections.connection.ConnectionWebhooks;
import de.tum.cit.aet.hephaestus.context.connections.connection.encryption.CredentialBundleConverter;
import de.tum.cit.aet.hephaestus.context.connections.contract.ProviderWriteGuard;
import de.tum.cit.aet.hephaestus.context.connections.integrations.CredentialBundle.BearerToken;
import de.tum.cit.aet.hephaestus.context.connections.integrations.ProviderResource;
import de.tum.cit.aet.hephaestus.context.connections.integrations.TokenCheck;
import de.tum.cit.aet.hephaestus.context.connections.integrations.WebhookSet;
import de.tum.cit.aet.hephaestus.context.integrations.gitlab.sync.webhooks.ingress.GitLabWebhookClient;
import de.tum.cit.aet.hephaestus.context.integrations.gitlab.sync.webhooks.ingress.GitLabWebhookClient.WebhookInfo;
import de.tum.cit.aet.hephaestus.organizations.workspaces.AccountType;
import de.tum.cit.aet.hephaestus.organizations.workspaces.Membership.WorkspaceRole;
import de.tum.cit.aet.hephaestus.organizations.workspaces.MembershipService;
import de.tum.cit.aet.hephaestus.organizations.workspaces.WorkspaceRepository;
import de.tum.cit.aet.hephaestus.platform.security.PublicApiUrls;
import de.tum.cit.aet.hephaestus.testconfig.BaseIntegrationTest;
import de.tum.cit.aet.hephaestus.testconfig.FixtureSql;
import de.tum.cit.aet.hephaestus.testconfig.PublicAddressRows;
import de.tum.cit.aet.hephaestus.testconfig.WorkspaceTestFixtures;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.web.reactive.function.client.WebClientResponseException;

/**
 * A GitLab connection in project-hook mode disconnects with a token that GitLab refuses, and the same group connects
 * again with a new token. Everything but GitLab's webhook API is the application's own.
 */
class GitLabReconnectWithPendingRemovalsIntegrationTest extends BaseIntegrationTest {
    private static final String ORIGIN = "https://gitlab.example.test";
    private static final String REFUSED_TOKEN = "refused-token";
    // One for each test: a connection of another test stays active with its own.
    private final String newToken = "new-token-" + UUID.randomUUID();

    @Autowired
    private ConnectionAdminService connectionAdmin;

    @Autowired
    private ConnectionLifecycle connectionLifecycle;

    @Autowired
    private ConnectionErasures erasures;

    @Autowired
    private GitLabConnectionStrategy gitLab;

    @Autowired
    private ProviderResourceCleanupDispatcher dispatcher;

    @Autowired
    private ConnectionRepository connections;

    @Autowired
    private ConnectionWebhooks webhooks;

    @Autowired
    private WorkspaceRepository workspaces;

    @Autowired
    private CredentialBundleConverter converter;

    @Autowired
    private TransactionTemplate transactions;

    @Autowired
    @FixtureSql.Rows
    private JdbcTemplate jdbc;

    @Autowired
    @FixtureSql.Rows
    private JdbcTemplate fixtureRows;

    @Autowired
    private AccountRepository accounts;

    @Autowired
    private MembershipService memberships;

    @Autowired
    private PublicApiUrls urls;

    /** The shared test double of the base context. */
    @Autowired
    private GitLabWebhookClient client;

    /** GitLab's webhooks by project, each a map from webhook id to URL. */
    private final Map<Long, Map<Long, String>> upstream = new ConcurrentHashMap<>();

    /** The status with which GitLab refuses the new token, or 200. */
    private final AtomicInteger newTokenStatus = new AtomicInteger(200);

    private final long groupId = randomId();
    private final long firstProject = randomId();
    private final long secondProject = randomId();

    @BeforeEach
    void fakeGitLab() {
        PublicAddressRows.belongTo(jdbc, urls);
        when(client.listProjectWebhooksWithCredentials(anyString(), anyString(), anyLong()))
                .thenAnswer(call -> {
                    requireAccepted(call.getArgument(1));
                    return upstream.getOrDefault(call.<Long>getArgument(2), Map.of()).entrySet().stream()
                            .map(hook -> new WebhookInfo(hook.getKey(), hook.getValue()))
                            .toList();
                });
        when(client.deregisterProjectWebhookWithCredentials(anyString(), anyString(), anyLong(), anyLong(), any()))
                .thenAnswer(call -> {
                    call.getArgument(4, ProviderWriteGuard.class).requireAllowed("gitlab.webhook.delete");
                    requireAccepted(call.getArgument(1));
                    Map<Long, String> listed = upstream.get(call.<Long>getArgument(2));
                    return listed != null && listed.remove(call.<Long>getArgument(3)) != null;
                });
    }

    @AfterEach
    void forgetGitLab() {
        reset(client);
        fixtureRows.update(
                "DELETE FROM provider_resource_operation WHERE parent_id IN (?, ?)",
                groupId + "/" + firstProject,
                groupId + "/" + secondProject);
    }

    @Test
    void shouldReconnectWhileTheRemovalOfEachProjectHookWaitsForAuthorizationAndFinishThemWithTheNewToken() {
        Connection owner = ownerOfProjectHooks();
        disconnect(owner);
        List<UUID> removals = removalsOf(owner);
        assertThat(removals).hasSize(2);
        assertThat(states()).containsOnly("NEEDS_AUTHORIZATION");
        // GitLab does not answer the attempts that the reconnect starts, so the test sees what the reconnect left.
        newTokenStatus.set(503);

        Connection reconnected = reconnect(owner);

        assertThat(reconnected.getId()).isEqualTo(owner.getId());
        assertThat(reconnected.getState()).isEqualTo(ConnectionState.ACTIVE);
        assertThat(ConnectionWebhookFixtures.nativeIds(hooksOf(owner))).doesNotContain("40", "41");
        assertThat(removalsOf(owner)).containsAll(removals);
        assertThat(upstream.get(firstProject)).containsOnlyKeys(40L);
        assertThat(upstream.get(secondProject)).containsOnlyKeys(41L);

        newTokenStatus.set(200);
        for (UUID removal : removals) {
            fixtureRows.update(
                    "UPDATE provider_resource_operation SET next_attempt_at = clock_timestamp() - interval '1 second'"
                            + " WHERE id = ?",
                    removal);
        }
        dispatcher.removeNow(owner.getWorkspaceId(), Objects.requireNonNull(owner.getId()), Instant.MAX);

        assertThat(upstream.get(firstProject)).isEmpty();
        assertThat(upstream.get(secondProject)).isEmpty();
        assertThat(removalsOf(owner)).doesNotContainAnyElementsOf(removals);
        assertThat(current(owner).getState()).isEqualTo(ConnectionState.ACTIVE);
    }

    @Test
    void shouldFinishTheRemovalsWithTheNewTokenAsSoonAsTheGroupConnectsAgain() {
        Connection owner = ownerOfProjectHooks();
        disconnect(owner);
        assertThat(states()).hasSize(2).containsOnly("NEEDS_AUTHORIZATION");

        Connection reconnected = reconnect(owner);

        assertThat(reconnected.getState()).isEqualTo(ConnectionState.ACTIVE);
        await().atMost(Duration.ofSeconds(15))
                .untilAsserted(() -> assertThat(states()).isEmpty());
        assertThat(upstream.get(firstProject)).isEmpty();
        assertThat(upstream.get(secondProject)).isEmpty();
    }

    /** The states of the removals of both project webhooks. */
    private List<String> states() {
        return fixtureRows
                .queryForList(
                        "SELECT state FROM provider_resource_operation WHERE parent_id IN (?, ?)",
                        String.class,
                        groupId + "/" + firstProject,
                        groupId + "/" + secondProject)
                .stream()
                .map(Objects::requireNonNull)
                .toList();
    }

    private void requireAccepted(String token) {
        int status = newToken.equals(token) ? newTokenStatus.get() : 401;
        if (status == 200) return;
        throw WebClientResponseException.create(
                status, HttpStatus.valueOf(status).getReasonPhrase(), HttpHeaders.EMPTY, new byte[0], null);
    }

    private Connection ownerOfProjectHooks() {
        upstream.put(firstProject, new ConcurrentHashMap<>(Map.of(40L, hookUrl())));
        upstream.put(secondProject, new ConcurrentHashMap<>(Map.of(41L, hookUrl())));
        return Objects.requireNonNull(transactions.execute(status -> {
            var workspace = workspaces.save(WorkspaceTestFixtures.activeWorkspace(
                    "reconnect-" + UUID.randomUUID().toString().substring(0, 8)));
            Connection connection =
                    new Connection(workspace.getId(), IntegrationKind.GITLAB, new GitLabConfig(ORIGIN, groupId, null));
            connection.setCredentials(new BearerToken(REFUSED_TOKEN, null), converter);
            ConnectionFixtures.reachState(connection, ConnectionState.ACTIVE);
            connection = connections.saveAndFlush(connection);
            webhooks.replace(
                    connection,
                    WebhookSet.NONE,
                    ConnectionWebhookFixtures.projectHooks(
                            ownershipHash(), new long[] {firstProject, secondProject}, new long[] {40L, 41L}));
            return connection;
        }));
    }

    private void disconnect(Connection owner) {
        ConnectionFixtures.disconnect(
                connectionLifecycle,
                erasures,
                current(owner),
                Cause.byAccount("DISCONNECT", "ADMIN", null, UUID.randomUUID().toString(), null),
                gitLab);
    }

    private Connection reconnect(Connection owner) {
        return connectionAdmin
                .createInlineConnection(
                        owner.getWorkspaceId(),
                        IntegrationKind.GITLAB,
                        new CheckedConnect.ReconnectSource(
                                new BearerToken(newToken, null),
                                owner.getId(),
                                new TokenCheck.Account("group", AccountType.ORG),
                                owner.getConfig()),
                        admin(owner.getWorkspaceId()))
                .connection();
    }

    private long admin(long workspace) {
        long account = Objects.requireNonNull(
                accounts.saveAndFlush(new Account("Connection admin")).getId());
        memberships.createMembership(workspaces.findById(workspace).orElseThrow(), account, WorkspaceRole.ADMIN);
        return account;
    }

    private Connection current(Connection owner) {
        return connections
                .findByIdAndWorkspaceId(owner.getId(), owner.getWorkspaceId())
                .orElseThrow();
    }

    private WebhookSet hooksOf(Connection owner) {
        return webhooks.find(owner.getWorkspaceId(), owner.getId());
    }

    private List<UUID> removalsOf(Connection owner) {
        return fixtureRows
                .queryForList(
                        "SELECT operation_id FROM provider_resource_operation_owner WHERE workspace_id = ? AND connection_id = ?",
                        UUID.class,
                        owner.getWorkspaceId(),
                        owner.getId())
                .stream()
                .map(Objects::requireNonNull)
                .toList();
    }

    /** A webhook at the address of this server: Hephaestus removes no other. */
    private String hookUrl() {
        return urls.originUri("/webhooks/gitlab/connections/1/key/route").toString();
    }

    private String ownershipHash() {
        return ProviderResource.fingerprint(hookUrl());
    }

    private static long randomId() {
        return Math.floorMod(UUID.randomUUID().getMostSignificantBits(), 1_000_000_000L) + 1;
    }
}
