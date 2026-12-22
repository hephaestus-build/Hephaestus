package de.tum.cit.aet.hephaestus.connections.connection;

import static de.tum.cit.aet.hephaestus.connections.connection.ConnectionHookFixtures.groupHook;
import static de.tum.cit.aet.hephaestus.connections.connection.ConnectionHookFixtures.projectHooks;
import static de.tum.cit.aet.hephaestus.connections.connection.ConnectionHookFixtures.subscription;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.assertj.core.api.Assertions.tuple;

import de.tum.cit.aet.hephaestus.accounts.identity.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.connections.api.HookDeliveryAuthority.Proof;
import de.tum.cit.aet.hephaestus.connections.api.HookSet;
import de.tum.cit.aet.hephaestus.connections.api.HookSet.Hook;
import de.tum.cit.aet.hephaestus.connections.api.HookSet.Target;
import de.tum.cit.aet.hephaestus.connections.api.IntegrationState;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionHooks.Holder;
import de.tum.cit.aet.hephaestus.testconfig.BaseIntegrationTest;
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

class ConnectionHooksIntegrationTest extends BaseIntegrationTest {
    private static final String HASH = "a".repeat(64);

    @Autowired
    private ConnectionHooks hooks;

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
        databaseTestUtils.cleanDatabase();
        workspace = workspaces.save(WorkspaceTestFixtures.activeWorkspace("hooks-a"));
        other = workspaces.save(WorkspaceTestFixtures.activeWorkspace("hooks-b"));
    }

    @Test
    void shouldReadBackEachKindOfHookSet() {
        Connection gitlab = gitlab(workspace, IntegrationState.ACTIVE);
        Connection outline = outline(workspace, IntegrationState.ACTIVE);

        assertThat(find(gitlab)).isEqualTo(HookSet.NONE);
        for (HookSet set : List.of(
                groupHook(73L, HASH),
                groupHook(74L, null),
                projectHooks(HASH, new long[] {7001L, 7002L}, new long[] {81L, 82L}),
                HookSet.NONE)) {
            store(gitlab, set);
            assertThat(find(gitlab)).isEqualTo(set);
        }
        HookSet subscribed = subscription("sub-1", "key/route");
        store(outline, subscribed);
        assertThat(find(outline)).isEqualTo(subscribed);
    }

    @Test
    void shouldReplaceOneProjectHookWithinItsRegistration() {
        Connection gitlab = gitlab(workspace, IntegrationState.ACTIVE);
        HookSet first = projectHooks(HASH, new long[] {7001L, 7002L}, new long[] {81L, 82L});
        store(gitlab, first);
        UUID registration = first.registration();
        assertThat(registration).isNotNull();
        Hook replacement = new Hook(UUID.randomUUID(), 7001L, "91", HASH);

        HookSet next = first.withProjectHook(registration, replacement);
        store(gitlab, next);

        assertThat(find(gitlab)).isEqualTo(next);
        assertThat(admits(gitlab, registration, replacement)).isTrue();
        assertThat(admits(gitlab, registration, first.projectHooks().getFirst()))
                .as("the replaced hook")
                .isFalse();
        assertThat(admits(gitlab, registration, first.projectHooks().getLast()))
                .as("the hook of the other project")
                .isTrue();
    }

    @Test
    void shouldChangeTheConnectionVersionWithItsHooks() {
        Connection gitlab = gitlab(workspace, IntegrationState.ACTIVE);
        long before = version(gitlab);

        store(gitlab, groupHook(73L, HASH));

        assertThat(version(gitlab)).isGreaterThan(before);
    }

    @Test
    void shouldAdmitOnlyTheExactHookOfTheCurrentRegistration() {
        Connection gitlab = gitlab(workspace, IntegrationState.ACTIVE);
        Connection neighbour = gitlab(other, IntegrationState.ACTIVE);
        HookSet set = groupHook(73L, HASH);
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
                .as("a project that the group hook does not name")
                .isFalse();

        // GitLab can answer the same native id for a hook that a later registration made.
        store(gitlab, groupHook(73L, HASH));

        assertThat(admits(gitlab, registration, hook)).isFalse();
    }

    @Test
    void shouldKeepTheAuthorityOfAnAdmittedDeliveryThroughAReplacementButNotThroughAReconnect() {
        Connection gitlab = gitlab(workspace, IntegrationState.ACTIVE);
        HookSet set = groupHook(73L, HASH);
        store(gitlab, set);
        UUID registration = set.registration();
        assertThat(registration).isNotNull();
        Proof proof = new Proof(registration, gitlab.getLifecycleGeneration());

        store(gitlab, groupHook(74L, HASH));
        assertThat(holds(gitlab, proof)).isTrue();

        move(gitlab, IntegrationState.UNINSTALLED);
        assertThat(holds(gitlab, proof)).isFalse();

        move(gitlab, IntegrationState.ACTIVE);
        assertThat(holds(gitlab, proof)).as("the same connection again").isFalse();
    }

    @Test
    void shouldFindTheHoldersOfANativeIdInEachWorkspaceAndState() {
        Connection mine = outline(workspace, IntegrationState.ACTIVE);
        Connection theirs = outline(other, IntegrationState.UNINSTALLED);
        Connection gitlab = gitlab(workspace, IntegrationState.ACTIVE);
        store(mine, subscription("sub-shared", "key/route-a"));
        store(theirs, subscription("sub-shared", "key/route-b"));
        store(gitlab, groupHook(73L, HASH));

        assertThat(hooks.holders(Target.SUBSCRIPTION, "sub-shared"))
                .extracting(Holder::workspaceId, Holder::connectionId, Holder::route)
                .containsExactlyInAnyOrder(
                        tuple(workspace.getId(), mine.getId(), "key/route-a"),
                        tuple(other.getId(), theirs.getId(), "key/route-b"));
        assertThat(hooks.holders(Target.SUBSCRIPTION, "sub-forged")).isEmpty();
        assertThat(hooks.holders(Target.GROUP, "73"))
                .extracting(Holder::connectionId)
                .containsExactly(gitlab.getId());
        assertThat(hooks.holders(Target.PROJECT, "73")).isEmpty();
    }

    @Test
    void shouldAnswerNothingAboutAConnectionOfAnotherWorkspace() {
        Connection gitlab = gitlab(workspace, IntegrationState.ACTIVE);
        store(gitlab, groupHook(73L, HASH));

        assertThat(hooks.find(other.getId(), gitlab.getId())).isEqualTo(HookSet.NONE);
    }

    @Test
    void shouldDecideAdmissionOnlyInTheTransactionThatHoldsTheConnection() {
        Connection gitlab = gitlab(workspace, IntegrationState.ACTIVE);
        Proof proof = new Proof(UUID.randomUUID(), gitlab.getLifecycleGeneration());

        assertThatThrownBy(() -> hooks.holds(workspace.getId(), gitlab.getId(), proof))
                .isInstanceOf(IllegalTransactionStateException.class);
        assertThatThrownBy(() ->
                        hooks.admits(workspace.getId(), gitlab.getId(), UUID.randomUUID(), UUID.randomUUID(), null))
                .isInstanceOf(IllegalTransactionStateException.class);
    }

    private Connection gitlab(Workspace owner, IntegrationState state) {
        return save(
                owner,
                IntegrationKind.GITLAB,
                new ConnectionConfig.GitLabConfig("https://hooks.example.test", 42L, null),
                state);
    }

    private Connection outline(Workspace owner, IntegrationState state) {
        return save(
                owner,
                IntegrationKind.OUTLINE,
                new ConnectionConfig.OutlineConfig("https://hooks.example.test"),
                state);
    }

    private Connection save(Workspace owner, IntegrationKind kind, ConnectionConfig config, IntegrationState state) {
        Connection connection = new Connection(owner.getId(), kind, "https://hooks.example.test", config);
        ConnectionFixtures.reachState(connection, state);
        return connections.save(connection);
    }

    private void store(Connection connection, HookSet set) {
        ConnectionHookFixtures.store(
                transactions, connections, hooks, connection.toRef().workspaceId(), connection.getId(), set);
    }

    private HookSet find(Connection connection) {
        return hooks.find(connection.toRef().workspaceId(), connection.getId());
    }

    private void move(Connection connection, IntegrationState state) {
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
        return Boolean.TRUE.equals(transactions.execute(status -> hooks.admits(
                connection.toRef().workspaceId(), connection.getId(), registration, hook.id(), hook.projectId())));
    }

    private boolean holds(Connection connection, Proof proof) {
        return Boolean.TRUE.equals(transactions.execute(
                status -> hooks.holds(connection.toRef().workspaceId(), connection.getId(), proof)));
    }
}
