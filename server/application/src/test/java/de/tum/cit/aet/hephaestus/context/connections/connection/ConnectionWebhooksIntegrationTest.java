package de.tum.cit.aet.hephaestus.context.connections.connection;

import static de.tum.cit.aet.hephaestus.context.connections.connection.ConnectionWebhookFixtures.groupHook;
import static de.tum.cit.aet.hephaestus.context.connections.connection.ConnectionWebhookFixtures.projectHooks;
import static de.tum.cit.aet.hephaestus.context.connections.connection.ConnectionWebhookFixtures.subscription;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.assertj.core.api.Assertions.tuple;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyBoolean;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import de.tum.cit.aet.hephaestus.accounts.identities.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.context.connections.connection.ConnectionWebhooks.Holder;
import de.tum.cit.aet.hephaestus.context.connections.contract.Event;
import de.tum.cit.aet.hephaestus.context.connections.contract.EventConnections;
import de.tum.cit.aet.hephaestus.context.connections.integrations.ConnectionConfig;
import de.tum.cit.aet.hephaestus.context.connections.integrations.WebhookSet;
import de.tum.cit.aet.hephaestus.context.connections.integrations.WebhookSet.Hook;
import de.tum.cit.aet.hephaestus.context.connections.integrations.WebhookSet.Target;
import de.tum.cit.aet.hephaestus.context.connections.integrations.WebhookSetup;
import de.tum.cit.aet.hephaestus.context.connections.integrations.WebhookSetup.Plan;
import de.tum.cit.aet.hephaestus.context.connections.integrations.WebhookSetup.Reason;
import de.tum.cit.aet.hephaestus.context.connections.rules.Upkeep.Question;
import de.tum.cit.aet.hephaestus.context.connections.rules.Upkeep.Waiting;
import de.tum.cit.aet.hephaestus.context.integrations.gitlab.connections.connection.GitLabConfig;
import de.tum.cit.aet.hephaestus.context.integrations.gitlab.sync.webhooks.ingress.GitLabProofFixture;
import de.tum.cit.aet.hephaestus.context.integrations.outline.connections.connection.OutlineConfig;
import de.tum.cit.aet.hephaestus.context.sync.inbox.ProviderEventProof;
import de.tum.cit.aet.hephaestus.organizations.workspaces.Workspace;
import de.tum.cit.aet.hephaestus.organizations.workspaces.WorkspaceRepository;
import de.tum.cit.aet.hephaestus.platform.tenancy.OrganizationJobs;
import de.tum.cit.aet.hephaestus.testconfig.BaseIntegrationTest;
import de.tum.cit.aet.hephaestus.testconfig.FixtureSql;
import de.tum.cit.aet.hephaestus.testconfig.HeldTransaction;
import de.tum.cit.aet.hephaestus.testconfig.WorkspaceTestFixtures;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.config.AutowireCapableBeanFactory;
import org.springframework.jdbc.core.JdbcTemplate;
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

    @Autowired
    private ConnectionLifecycle lifecycle;

    @Autowired
    @FixtureSql.Rows
    private JdbcTemplate jdbc;

    @Autowired
    @FixtureSql.Rows
    private JdbcTemplate fixtureRows;

    @Autowired
    private AutowireCapableBeanFactory beans;

    @Autowired
    private EventConnections deliveries;

    @Autowired
    private List<ProviderEventProof> proofs;

    private Workspace workspace;
    private Workspace other;

    @BeforeEach
    void setUp() {
        webhooks = fixtureSql.asWorkspaceCaller(webhooks);
        connections = fixtureSql.asWorkspaceCaller(connections);
        lifecycle = fixtureSql.asWorkspaceCaller(lifecycle);
        databaseTestUtils.cleanDatabase();
        workspace = workspaces.save(WorkspaceTestFixtures.activeWorkspace("hooks-a"));
        other = workspaces.save(WorkspaceTestFixtures.activeWorkspace("hooks-b"));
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
        var proof = reference(gitlab);

        store(gitlab, groupHook(74L, HASH));
        assertThat(holds(proof)).isTrue();

        move(gitlab, ConnectionState.DISCONNECTED);
        assertThat(holds(proof)).isFalse();

        move(gitlab, ConnectionState.ACTIVE);
        assertThat(holds(proof)).as("the same connection again").isFalse();
    }

    @Test
    void shouldMakeADisconnectWaitUntilTheWriteCommits() throws Exception {
        var connection = gitlab(workspace, ConnectionState.ACTIVE);
        var proof = reference(connection);
        var write = HeldTransaction.holdIn(
                in(connection), jdbc, () -> assertThat(deliveries.holds(proof)).isTrue());
        var disconnect = CompletableFuture.runAsync(
                OrganizationJobs.capture(() -> move(connection, ConnectionState.DISCONNECTED)),
                Thread::startVirtualThread);
        write.commitAfter(disconnect, () -> assertThat(disconnect).isNotDone());
        disconnect.join();
        assertThat(holds(proof)).isFalse();
    }

    @Test
    void shouldFindTheHoldersOfANativeIdInEachWorkspaceAndState(@Autowired ConnectionWebhooks unbound) {
        Connection mine = outline(workspace, ConnectionState.ACTIVE);
        Connection theirs = outline(other, ConnectionState.DISCONNECTED);
        Connection gitlab = gitlab(workspace, ConnectionState.ACTIVE);
        store(mine, subscription("sub-shared", "key/route-a"));
        store(theirs, subscription("sub-shared", "key/route-b"));
        store(gitlab, groupHook(73L, HASH));

        assertThat(unbound.holders(Target.SUBSCRIPTION, "sub-shared"))
                .extracting(Holder::workspaceId, Holder::connectionId, Holder::route)
                .containsExactlyInAnyOrder(
                        tuple(workspace.getId(), mine.getId(), "key/route-a"),
                        tuple(other.getId(), theirs.getId(), "key/route-b"));
        assertThat(unbound.holders(Target.SUBSCRIPTION, "sub-forged")).isEmpty();
        assertThat(unbound.holders(Target.GROUP, "73"))
                .extracting(Holder::connectionId)
                .containsExactly(gitlab.getId());
        assertThat(unbound.holders(Target.PROJECT, "73")).isEmpty();
    }

    /** The server that asked is gone, so the next one has only the database. */
    @Test
    void shouldGoOnWithTheWaitAndTheTriesAfterARestart() {
        Connection gitlab = gitlab(workspace, ConnectionState.ACTIVE);
        WebhookSetup tool = mock();
        when(tool.kind()).thenReturn(IntegrationKind.GITLAB);
        when(tool.plan(any(), anyBoolean())).thenReturn(new Plan.Keep(Reason.NO_ANSWER));

        startedServer().check(workspace.getId(), tool, false, Duration.ZERO);

        assertThat(startedServer().isDue(workspace.getId(), gitlab.getId(), tool))
                .isFalse();
        fixtureRows.update(
                "UPDATE connection SET webhook_check_next_at = now() - interval '1 second' WHERE id = ?",
                gitlab.getId());
        assertThat(startedServer().isDue(workspace.getId(), gitlab.getId(), tool))
                .isTrue();

        startedServer().check(workspace.getId(), tool, false, Duration.ZERO);

        assertThat(current(gitlab).webhookWait()).isNotNull().satisfies(wait -> {
            assertThat(wait.tries()).isEqualTo(2);
            assertThat(wait.next()).isAfter(Instant.now().plus(Duration.ofMinutes(9)));
        });
    }

    /** An admin can complete a request, or change the connection, that they started before the check. */
    @Test
    void shouldStoreAWaitBesideAnotherChangeOfTheConnection() {
        Connection gitlab = gitlab(workspace, ConnectionState.ACTIVE);
        Connection neighbour = gitlab(other, ConnectionState.ACTIVE);
        Connection readBefore = current(gitlab);
        Waiting wait = waitOf(gitlab);

        webhooks.storeWait(gitlab, wait);

        assertThat(version(gitlab)).isEqualTo(readBefore.getVersion());
        readBefore.setDisplayName("Changed at the same time");
        connections.saveAndFlush(readBefore);
        assertThat(current(gitlab).getDisplayName()).isEqualTo("Changed at the same time");
        assertThat(current(gitlab).webhookWait()).isEqualTo(wait);
        assertThat(current(neighbour).webhookWait()).isNull();
    }

    @Test
    void shouldEndAWaitWithTheConnectionAndStoreNoneOfItsEarlierLife() {
        Connection gitlab = gitlab(workspace, ConnectionState.ACTIVE);
        webhooks.storeWait(gitlab, waitOf(gitlab));

        ConnectionFixtures.end(lifecycle, current(gitlab));

        assertThat(current(gitlab).webhookWait()).isNull();
        webhooks.storeWait(gitlab, waitOf(gitlab));
        assertThat(current(gitlab).webhookWait()).as("a check that ends late").isNull();

        move(gitlab, ConnectionState.ACTIVE);
        webhooks.storeWait(gitlab, waitOf(gitlab));
        assertThat(current(gitlab).webhookWait())
                .as("the same connection again")
                .isNull();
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
    void shouldRefuseAReferenceThatConnectionsDidNotIssue() {
        var foreign = new Event.Connection() {};
        assertThatThrownBy(() -> holds(foreign)).isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void shouldDecideAdmissionOnlyInTheTransactionThatHoldsTheConnection() {
        Connection gitlab = gitlab(workspace, ConnectionState.ACTIVE);
        var proof = reference(gitlab);

        assertThatThrownBy(() -> deliveries.holds(proof)).isInstanceOf(IllegalTransactionStateException.class);
        assertThatThrownBy(() ->
                        webhooks.admits(workspace.getId(), gitlab.getId(), UUID.randomUUID(), UUID.randomUUID(), null))
                .isInstanceOf(IllegalTransactionStateException.class);
    }

    private Connection gitlab(Workspace owner, ConnectionState state) {
        return save(owner, IntegrationKind.GITLAB, new GitLabConfig("https://gitlab.lrz.de", 42L, null), state);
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
        in(connection)
                .executeWithoutResult(status -> ConnectionFixtures.reachState(
                        connections
                                .findByIdAndWorkspaceId(
                                        connection.getId(), connection.toRef().workspaceId())
                                .orElseThrow(),
                        state));
    }

    private TransactionTemplate in(Connection connection) {
        return fixtureSql.transactionsOf(connection.getWorkspaceId());
    }

    private long version(Connection connection) {
        return current(connection).getVersion();
    }

    private Connection current(Connection connection) {
        return connections
                .findByIdAndWorkspaceId(connection.getId(), connection.toRef().workspaceId())
                .orElseThrow();
    }

    private WebhookRegistrar startedServer() {
        return fixtureSql.asWorkspaceCaller(beans.createBean(WebhookRegistrar.class));
    }

    private static Waiting waitOf(Connection connection) {
        var question = new Question(connection.getCredentialsGeneration(), Set.of(7001L, 7002L));
        return new Waiting(question, 3, Instant.parse("2026-12-27T04:00:00Z"));
    }

    private boolean admits(Connection connection, UUID registration, Hook hook) {
        return Boolean.TRUE.equals(in(connection)
                .execute(status -> webhooks.admits(
                        connection.toRef().workspaceId(),
                        connection.getId(),
                        registration,
                        hook.id(),
                        hook.projectId())));
    }

    private Event.Connection reference(Connection connection) {
        return GitLabProofFixture.reference(
                proofs,
                "https://gitlab.lrz.de",
                workspace.getId(),
                connection.getId(),
                42L,
                connection.getLifecycleGeneration());
    }

    private boolean holds(Event.Connection proof) {
        return Boolean.TRUE.equals(
                fixtureSql.transactionsOf(workspace.getId()).execute(status -> deliveries.holds(proof)));
    }
}
