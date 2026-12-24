package de.tum.cit.aet.hephaestus.connections.connection;

import static de.tum.cit.aet.hephaestus.connections.connection.ConnectionWebhookFixtures.groupHook;
import static de.tum.cit.aet.hephaestus.connections.connection.ConnectionWebhookFixtures.projectHooks;
import static de.tum.cit.aet.hephaestus.connections.connection.ConnectionWebhookFixtures.subscription;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.assertj.core.api.Assertions.tuple;

import de.tum.cit.aet.hephaestus.accounts.identity.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionWebhooks.Holder;
import de.tum.cit.aet.hephaestus.connections.connection.WebhookDeliveryAuthority.Proof;
import de.tum.cit.aet.hephaestus.connections.provider.ConnectionConfig;
import de.tum.cit.aet.hephaestus.connections.provider.WebhookSet;
import de.tum.cit.aet.hephaestus.connections.provider.WebhookSet.Hook;
import de.tum.cit.aet.hephaestus.connections.provider.WebhookSet.Target;
import de.tum.cit.aet.hephaestus.connections.provider.gitlab.connection.GitLabConfig;
import de.tum.cit.aet.hephaestus.connections.provider.outline.connection.OutlineConfig;
import de.tum.cit.aet.hephaestus.testconfig.BaseIntegrationTest;
import de.tum.cit.aet.hephaestus.testconfig.Unique;
import de.tum.cit.aet.hephaestus.testconfig.WorkspaceTestFixtures;
import de.tum.cit.aet.hephaestus.workspaces.Workspace;
import de.tum.cit.aet.hephaestus.workspaces.WorkspaceRepository;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.transaction.IllegalTransactionStateException;
import org.springframework.transaction.support.TransactionTemplate;

class ConnectionWebhooksIntegrationTest extends BaseIntegrationTest {
    private static final String HASH = "a".repeat(64);

    @Autowired
    private ConnectionWebhooks webhooks;

    @Autowired
    private ConnectionRepository connections;

    @Autowired
    private WorkspaceRepository workspaces;

    @Autowired
    private TransactionTemplate transactions;

    private Workspace workspace;
    private Workspace other;

    @BeforeEach
    void setUp() {
        workspace = workspaces.save(WorkspaceTestFixtures.activeWorkspace(Unique.name("hooks-a")));
        other = workspaces.save(WorkspaceTestFixtures.activeWorkspace(Unique.name("hooks-b")));
    }

    @Test
    void shouldReadBackEachKindOfHookSet() {
        Connection gitlab = gitlab(workspace, ConnectionState.ACTIVE);
        Connection outline = outline(workspace, ConnectionState.ACTIVE);

        assertThat(find(gitlab)).isEqualTo(WebhookSet.NONE);
        for (WebhookSet set : List.of(
                groupHook(73L, HASH),
                groupHook(74L, null),
                projectHooks(HASH, new long[] {7001L, 7002L}, new long[] {81L, 82L}),
                WebhookSet.NONE)) {
            store(gitlab, set);
            assertThat(find(gitlab)).isEqualTo(set);
        }
        WebhookSet subscribed = subscription("sub-1", "key/route");
        store(outline, subscribed);
        assertThat(find(outline)).isEqualTo(subscribed);
    }

    @Test
    void shouldReplaceOneProjectHookWithinItsRegistration() {
        Connection gitlab = gitlab(workspace, ConnectionState.ACTIVE);
        WebhookSet first = projectHooks(HASH, new long[] {7001L, 7002L}, new long[] {81L, 82L});
        store(gitlab, first);
        UUID registration = first.registration();
        assertThat(registration).isNotNull();
        Hook replacement = new Hook(UUID.randomUUID(), 7001L, "91", HASH);

        WebhookSet next = first.withProjectHook(registration, replacement);
        store(gitlab, next);

        assertThat(find(gitlab)).isEqualTo(next);
        assertThat(admits(gitlab, registration, replacement)).isTrue();
        assertThat(admits(gitlab, registration, first.projectHooks().getFirst()))
                .as("the replaced webhook")
                .isFalse();
        assertThat(admits(gitlab, registration, first.projectHooks().getLast()))
                .as("the webhook of the other project")
                .isTrue();
    }

    @Test
    void shouldChangeTheConnectionVersionWithItsHooks() {
        Connection gitlab = gitlab(workspace, ConnectionState.ACTIVE);
        long before = version(gitlab);

        store(gitlab, groupHook(73L, HASH));

        assertThat(version(gitlab)).isGreaterThan(before);
    }

    @Test
    void shouldAdmitOnlyTheExactHookOfTheCurrentRegistration() {
        Connection gitlab = gitlab(workspace, ConnectionState.ACTIVE);
        Connection neighbour = gitlab(other, ConnectionState.ACTIVE);
        WebhookSet set = groupHook(73L, HASH);
        store(gitlab, set);
        UUID registration = set.registration();
        assertThat(registration).isNotNull();
        Hook hook = set.hooks().getFirst();

        assertThat(admits(gitlab, registration, hook)).isTrue();
        assertThat(admits(neighbour, registration, hook)).isFalse();
        assertThat(admits(gitlab, UUID.randomUUID(), hook)).isFalse();
        assertThat(admits(gitlab, registration, new Hook(UUID.randomUUID(), null, "73", HASH)))
                .isFalse();
        assertThat(admits(gitlab, registration, new Hook(hook.id(), 7001L, "73", HASH)))
                .as("a project that the group webhook does not name")
                .isFalse();

        // GitLab can answer the same native id for a webhook that a later registration made.
        store(gitlab, groupHook(73L, HASH));

        assertThat(admits(gitlab, registration, hook)).isFalse();
    }

    @Test
    void shouldKeepTheAuthorityOfAnAdmittedDeliveryThroughAReplacementButNotThroughAReconnect() {
        Connection gitlab = gitlab(workspace, ConnectionState.ACTIVE);
        WebhookSet set = groupHook(73L, HASH);
        store(gitlab, set);
        UUID registration = set.registration();
        assertThat(registration).isNotNull();
        Proof proof = new Proof(registration, gitlab.getLifecycleGeneration());

        store(gitlab, groupHook(74L, HASH));
        assertThat(holds(gitlab, proof)).isTrue();

        move(gitlab, ConnectionState.DISCONNECTED);
        assertThat(holds(gitlab, proof)).isFalse();

        move(gitlab, ConnectionState.ACTIVE);
        assertThat(holds(gitlab, proof)).as("the same connection again").isFalse();
    }

    @Test
    void shouldFindTheHoldersOfANativeIdInEachWorkspaceAndState() {
        Connection mine = outline(workspace, ConnectionState.ACTIVE);
        Connection theirs = outline(other, ConnectionState.DISCONNECTED);
        Connection gitlab = gitlab(workspace, ConnectionState.ACTIVE);
        String shared = Unique.name("sub-shared");
        long group = Unique.id();
        store(mine, subscription(shared, "key/route-a"));
        store(theirs, subscription(shared, "key/route-b"));
        store(gitlab, groupHook(group, HASH));

        assertThat(webhooks.holders(Target.SUBSCRIPTION, shared))
                .extracting(Holder::workspaceId, Holder::connectionId, Holder::route)
                .containsExactlyInAnyOrder(
                        tuple(workspace.getId(), mine.getId(), "key/route-a"),
                        tuple(other.getId(), theirs.getId(), "key/route-b"));
        assertThat(webhooks.holders(Target.SUBSCRIPTION, "sub-forged")).isEmpty();
        assertThat(webhooks.holders(Target.GROUP, Long.toString(group)))
                .extracting(Holder::connectionId)
                .containsExactly(gitlab.getId());
        assertThat(webhooks.holders(Target.PROJECT, Long.toString(group))).isEmpty();
    }

    @Test
    void shouldAnswerNothingAboutAConnectionOfAnotherWorkspace() {
        Connection gitlab = gitlab(workspace, ConnectionState.ACTIVE);
        store(gitlab, groupHook(73L, HASH));

        assertThat(webhooks.hasWebhook(workspace.getId(), gitlab.getId())).isTrue();
        assertThat(webhooks.hasWebhook(other.getId(), gitlab.getId())).isFalse();
        assertThat(webhooks.find(other.getId(), gitlab.getId())).isEqualTo(WebhookSet.NONE);
    }

    @Test
    void shouldDecideAdmissionOnlyInTheTransactionThatHoldsTheConnection() {
        Connection gitlab = gitlab(workspace, ConnectionState.ACTIVE);
        Proof proof = new Proof(UUID.randomUUID(), gitlab.getLifecycleGeneration());

        assertThatThrownBy(() -> webhooks.holds(workspace.getId(), gitlab.getId(), proof))
                .isInstanceOf(IllegalTransactionStateException.class);
        assertThatThrownBy(() ->
                        webhooks.admits(workspace.getId(), gitlab.getId(), UUID.randomUUID(), UUID.randomUUID(), null))
                .isInstanceOf(IllegalTransactionStateException.class);
    }

    private Connection gitlab(Workspace owner, ConnectionState state) {
        return save(owner, IntegrationKind.GITLAB, new GitLabConfig("https://hooks.example.test", 42L, null), state);
    }

    private Connection outline(Workspace owner, ConnectionState state) {
        return save(
                owner, IntegrationKind.OUTLINE, new OutlineConfig("https://hooks.example.test", "outline-team"), state);
    }

    private Connection save(Workspace owner, IntegrationKind kind, ConnectionConfig config, ConnectionState state) {
        Connection connection = new Connection(owner.getId(), kind, config);
        ConnectionFixtures.reachState(connection, state);
        return connections.save(connection);
    }

    private void store(Connection connection, WebhookSet set) {
        ConnectionWebhookFixtures.store(
                transactions, connections, webhooks, connection.toRef().workspaceId(), connection.getId(), set);
    }

    private WebhookSet find(Connection connection) {
        return webhooks.find(connection.toRef().workspaceId(), connection.getId());
    }

    private void move(Connection connection, ConnectionState state) {
        transactions.executeWithoutResult(status -> ConnectionFixtures.reachState(
                connections
                        .findByIdAndWorkspaceId(
                                connection.getId(), connection.toRef().workspaceId())
                        .orElseThrow(),
                state));
    }

    private long version(Connection connection) {
        return connections
                .findByIdAndWorkspaceId(connection.getId(), connection.toRef().workspaceId())
                .orElseThrow()
                .getVersion();
    }

    private boolean admits(Connection connection, UUID registration, Hook hook) {
        return Boolean.TRUE.equals(transactions.execute(status -> webhooks.admits(
                connection.toRef().workspaceId(), connection.getId(), registration, hook.id(), hook.projectId())));
    }

    private boolean holds(Connection connection, Proof proof) {
        return Boolean.TRUE.equals(transactions.execute(
                status -> webhooks.holds(connection.toRef().workspaceId(), connection.getId(), proof)));
    }
}
