package de.tum.cit.aet.hephaestus.context.connections.connection;

import static de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.ConnectedRepositoryFixtures.connectedRepository;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;

import de.tum.cit.aet.hephaestus.accounts.account.domain.Account;
import de.tum.cit.aet.hephaestus.accounts.account.domain.AccountRepository;
import de.tum.cit.aet.hephaestus.accounts.identities.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.context.connections.connection.ActiveConnections.ConnectionStatus;
import de.tum.cit.aet.hephaestus.context.connections.connection.CheckedConnect.ReconnectSource;
import de.tum.cit.aet.hephaestus.context.connections.connection.ConnectionLifecycle.Cause;
import de.tum.cit.aet.hephaestus.context.connections.connection.RecordedConnections.EndedConnections;
import de.tum.cit.aet.hephaestus.context.connections.connection.encryption.CredentialBundleConverter;
import de.tum.cit.aet.hephaestus.context.connections.contract.RepositorySelection;
import de.tum.cit.aet.hephaestus.context.connections.integrations.ConnectionConfig;
import de.tum.cit.aet.hephaestus.context.connections.integrations.ConnectionStrategy;
import de.tum.cit.aet.hephaestus.context.connections.integrations.CredentialBundle.BearerToken;
import de.tum.cit.aet.hephaestus.context.connections.integrations.TokenCheck;
import de.tum.cit.aet.hephaestus.context.integrations.github.connections.connection.GitHubPatConfig;
import de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.repository.ConnectedRepository;
import de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.repository.ConnectedRepositoryRepository;
import de.tum.cit.aet.hephaestus.context.integrations.gitlab.connections.connection.GitLabConfig;
import de.tum.cit.aet.hephaestus.context.integrations.outline.connections.connection.OutlineConfig;
import de.tum.cit.aet.hephaestus.context.sync.SyncJob;
import de.tum.cit.aet.hephaestus.context.sync.SyncJobRequest;
import de.tum.cit.aet.hephaestus.context.sync.SyncJobTrigger;
import de.tum.cit.aet.hephaestus.context.sync.SyncJobType;
import de.tum.cit.aet.hephaestus.context.sync.SyncRequests;
import de.tum.cit.aet.hephaestus.organizations.workspaces.AccountType;
import de.tum.cit.aet.hephaestus.organizations.workspaces.Membership;
import de.tum.cit.aet.hephaestus.organizations.workspaces.MembershipService;
import de.tum.cit.aet.hephaestus.organizations.workspaces.WorkspaceRepository;
import de.tum.cit.aet.hephaestus.platform.tenancy.OrganizationJobs;
import de.tum.cit.aet.hephaestus.testconfig.BaseIntegrationTest;
import de.tum.cit.aet.hephaestus.testconfig.FixtureSql;
import de.tum.cit.aet.hephaestus.testconfig.HeldTransaction;
import de.tum.cit.aet.hephaestus.testconfig.WorkspaceTestFixtures;
import jakarta.persistence.EntityManager;
import java.time.Instant;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.NullSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.dao.OptimisticLockingFailureException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.web.server.ResponseStatusException;

class ConnectionLifecycleIntegrationTest extends BaseIntegrationTest {
    private static final String TEAM = "lifecycle-team";

    @Autowired
    private WorkspaceRepository workspaces;

    @Autowired
    private AccountRepository accounts;

    @Autowired
    private MembershipService memberships;

    @Autowired
    private ConnectionAdminService admin;

    @Autowired
    private ConnectionRepository connections;

    @Autowired
    private EntityManager entityManager;

    @Autowired
    @FixtureSql.Rows
    private JdbcTemplate jdbc;

    @Autowired
    @FixtureSql.Rows
    private JdbcTemplate fixtureRows;

    @Autowired
    private ConnectionService service;

    @Autowired
    private ConnectionLifecycle connectionLifecycle;

    @Autowired
    private ReplaceToken tokens;

    @Autowired
    private StoreCredential storeCredential;

    @Autowired
    private ConnectionProvisioning connect;

    @Autowired
    private ActiveConnections activeConnections;

    @Autowired
    private ConnectionStatus connectionStatus;

    @Autowired
    private EndedConnections endedConnections;

    @Autowired
    private ConnectedRepositoryRepository monitors;

    @Autowired
    private CredentialBundleConverter credentials;

    @Autowired
    private ConnectionLocks locks;

    @Autowired
    private SyncRequests requests;

    /** Each call of this test binds the workspace that it names, as its request or job does. */
    @BeforeEach
    void bindEachCall() {
        admin = fixtureSql.asWorkspaceCaller(admin);
        connections = fixtureSql.asWorkspaceCaller(connections);
        service = fixtureSql.asWorkspaceCaller(service);
        connectionLifecycle = fixtureSql.asWorkspaceCaller(connectionLifecycle);
        tokens = fixtureSql.asWorkspaceCaller(tokens);
        storeCredential = fixtureSql.asWorkspaceCaller(storeCredential);
        connect = fixtureSql.asWorkspaceCaller(connect);
        activeConnections = fixtureSql.asWorkspaceCaller(activeConnections);
        connectionStatus = fixtureSql.asWorkspaceCaller(connectionStatus);
        endedConnections = fixtureSql.asWorkspaceCaller(endedConnections);
        monitors = fixtureSql.asWorkspaceCaller(monitors);
        locks = fixtureSql.asWorkspaceCaller(locks);
        requests = fixtureSql.asWorkspaceCaller(requests);
    }

    /** What a caller says about its event proves nothing, also if it uses the words of a person's connect. */
    @ParameterizedTest
    @ValueSource(strings = {"INSTALL_BIND", "INITIATE", "OAUTH_COMPLETE"})
    void shouldRejectAnUnverifiedRevivalWithoutChangingTheConnectionItsAuditOrItsSync(String event) {
        var original = connection();
        var sync = beginSync(original);
        connectionLifecycle.replace(original, cause("UNINSTALL", "first", "Disconnected"), original.getId());
        var stopped = current(original);
        long generation = stopped.getLifecycleGeneration();
        long credentialGeneration = stopped.getCredentialsGeneration();
        String selectSync = "SELECT status, cancel_requested, finished_at FROM sync_job WHERE id = ?";
        long syncId = Objects.requireNonNull(sync.getId());
        var closed = fixtureRows.queryForMap(selectSync, syncId);
        assertThat(closed).containsEntry("status", "CANCELLED");
        assertThatThrownBy(() -> connectionLifecycle.connectNew(stopped, cause(event, "second", "Invalid")))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("cannot change from");
        var current = current(stopped);
        assertThat(current.getState()).isEqualTo(ConnectionState.DISCONNECTED);
        assertThat(current.getLifecycleGeneration()).isEqualTo(generation);
        assertThat(current.getCredentialsGeneration()).isEqualTo(credentialGeneration);
        assertThat(current.getCredentialsEncrypted()).isNull();
        assertThat(reasons(current)).containsExactly("Disconnected");
        assertThat(fixtureRows.queryForMap(selectSync, syncId)).isEqualTo(closed);
    }

    @Test
    void shouldKeepWhatTheErasureWroteToAnEndedConnection() {
        var original = connection();
        connectionLifecycle.endAgain(original, cause("RESTORE", "end", "Ended"), Instant.now(), false);
        assertThat(current(original).getEraseAfter()).isNotNull();

        connectionLifecycle.disconnectForErasure(original, cause("PURGE", "purge", "Purged"), () -> {
            entityManager.clear();
            var row = current(original);
            row.setDisplayName("Written by the erasure");
            connections.saveAndFlush(row);
            entityManager.clear();
        });

        assertThat(current(original).getDisplayName()).isEqualTo("Written by the erasure");
        assertThat(current(original).getEraseAfter()).isNull();
    }

    @ParameterizedTest
    @NullSource
    @ValueSource(strings = "delivery-1")
    void shouldNotEraseTheReconnectedGenerationWhenADisconnectIsReplayed(@Nullable String correlation) {
        var original = connection();
        var oldMonitor = monitor(original, "before");
        var calls = new AtomicInteger();
        var disconnect = cause("DISCONNECT", correlation, "Disconnected");
        connectionLifecycle.disconnectForErasure(original, disconnect, () -> {
            calls.incrementAndGet();
            monitors.deleteById(oldMonitor.getId());
        });
        assertThat(monitors.existsById(oldMonitor.getId())).isFalse();
        var active = Objects.requireNonNull(in(original.getWorkspaceId()).execute(status -> {
            var row = current(original);
            row.setCredentials(new BearerToken("new-generation", null), credentials);
            return connectionLifecycle.connect(
                    row,
                    new ReconnectSource(
                            new BearerToken("new-generation", null),
                            row.getId(),
                            new TokenCheck.Account("group", AccountType.ORG),
                            row.getConfig()),
                    null);
        }));
        assertThat(active.getId()).isEqualTo(original.getId());
        assertThat(active.getLifecycleGeneration()).isEqualTo(original.getLifecycleGeneration() + 2);
        var replacementMonitor = monitor(active, "after");
        long generation = active.getLifecycleGeneration();
        long credentialGeneration = active.getCredentialsGeneration();
        assertThatThrownBy(() -> connectionLifecycle.disconnectForErasure(original, disconnect, () -> {
                    calls.incrementAndGet();
                    monitors.deleteById(replacementMonitor.getId());
                }))
                .isInstanceOf(OptimisticLockingFailureException.class);
        assertThat(current(active).getState()).isEqualTo(ConnectionState.ACTIVE);
        assertThat(current(active).getLifecycleGeneration()).isEqualTo(generation);
        assertThat(current(active).getCredentialsGeneration()).isEqualTo(credentialGeneration);
        assertThat(service.findActiveBearerToken(active.getWorkspaceId(), IntegrationKind.GITHUB)
                        .orElseThrow()
                        .token())
                .isEqualTo("new-generation");
        assertThat(monitors.existsById(replacementMonitor.getId())).isTrue();
        assertThat(calls).hasValue(1);
        assertThat(auditCount(active)).isEqualTo(2);
    }

    /**
     * A provider names every removal of one account with the same ID. Outline holds nothing here that must be removed
     * first, so the same account can connect again at once.
     */
    @Test
    void shouldEndTheConnectionEachTimeTheProviderReportsARemovalWithTheSameId() {
        var original = connection(IntegrationKind.OUTLINE, new OutlineConfig("https://outline.example.test", TEAM));
        assertThat(removedAtProvider(original)).isTrue();
        ConnectionFixtures.connect(connectionLifecycle, current(original));

        assertThat(removedAtProvider(original)).isTrue();

        assertThat(current(original).getState()).isEqualTo(ConnectionState.DISCONNECTED);
        assertThat(auditCount(original)).isEqualTo(3);
        assertThat(removedAtProvider(original))
                .as("a delivery of the removal that already ended it")
                .isFalse();
    }

    /** The team ID can have 128 characters, and the ID of a request in the history has at most 64. */
    @ParameterizedTest
    @ValueSource(ints = {64, 128})
    void shouldRecordTheConnectWhenTheProviderConfirmsALongTeamId(int length) {
        var ended = connection(
                IntegrationKind.OUTLINE, new OutlineConfig("https://outline.example.test", "k".repeat(length)));
        ConnectionFixtures.end(connectionLifecycle, ended);

        ConnectionFixtures.connect(connectionLifecycle, current(ended));

        assertThat(current(ended).getState()).isEqualTo(ConnectionState.ACTIVE);
        assertThat(fixtureRows.queryForList(
                        "SELECT correlation_id FROM connection_audit"
                                + " WHERE workspace_id = ? AND connection_id = ? AND event_type = 'OAUTH_COMPLETE'",
                        String.class,
                        ended.getWorkspaceId(),
                        ended.getId()))
                .singleElement()
                .satisfies(correlation -> assertThat(correlation).startsWith("oauth-" + ended.getId() + "-"));
    }

    private boolean removedAtProvider(Connection connection) {
        return connectionLifecycle.record(
                connection.getWorkspaceId(),
                IntegrationKind.OUTLINE,
                connection.getId(),
                TEAM,
                "PROVIDER_UNINSTALLED",
                "removal-of-one-account",
                "Removed");
    }

    @Test
    void shouldKeepTheReasonGenerationAndAuditWhenTheSameStateIsRequestedAgain() {
        var original = connection();
        connectionLifecycle.replace(original, cause("UNINSTALL", "first", "Disconnected"), original.getId());
        var stopped = current(original);
        assertThat(connectionLifecycle.replace(stopped, cause("UNINSTALL", "different", "Ignored"), stopped.getId()))
                .isFalse();
        var current = current(original);
        assertThat(current.getLifecycleGeneration()).isEqualTo(stopped.getLifecycleGeneration());
        assertThat(reasons(current)).containsExactly("Disconnected");
    }

    @Test
    void shouldStoreNoTokenWhenADisconnectCommitsWhileItsReplacementWaits() throws Exception {
        var original = connection();
        var disconnect = HeldTransaction.holdIn(
                in(original.getWorkspaceId()), jdbc, () -> disconnect(original, "disconnect-first"));

        var replacement = CompletableFuture.supplyAsync(
                OrganizationJobs.captureSupplier(() -> replaceToken(original, "too-late", original.fencingToken())));
        disconnect.commitAfter(replacement, () -> assertThat(replacement).isNotDone());

        assertThat(replacement.get(20, TimeUnit.SECONDS)).isEmpty();
        assertThat(current(original).getState()).isEqualTo(ConnectionState.DISCONNECTED);
        assertThat(current(original).getCredentialsGeneration()).isEqualTo(original.getCredentialsGeneration());
    }

    @Test
    void shouldEndTheReplacedCredentialWhenADisconnectWaitsForItsReplacement() throws Exception {
        var original = connection();
        var replacement = HeldTransaction.holdIn(
                in(original.getWorkspaceId()),
                jdbc,
                () -> assertThat(replaceToken(original, "replacement", original.fencingToken()))
                        .isPresent());

        var disconnect =
                CompletableFuture.runAsync(OrganizationJobs.capture(() -> disconnect(original, "disconnect-second")));
        replacement.commitAfter(disconnect, () -> assertThat(disconnect).isNotDone());

        disconnect.get(20, TimeUnit.SECONDS);
        assertThat(current(original).getState()).isEqualTo(ConnectionState.DISCONNECTED);
        assertThat(current(original).getCredentialsGeneration()).isEqualTo(original.getCredentialsGeneration() + 1);
    }

    @Test
    void shouldStoreNoCredentialOnAConnectionThatChangedAfterItWasRead() {
        var stale = connection();
        assertThat(replaceToken(stale, "stored-meanwhile", stale.fencingToken()))
                .isPresent();
        long entries = auditCount(stale);

        assertThatThrownBy(() -> in(stale.getWorkspaceId())
                        .executeWithoutResult(status -> storeCredential.store(
                                stale, new BearerToken("from-a-stale-row", null), cause("TEST", null, "Stale"))))
                .isInstanceOf(OptimisticLockingFailureException.class);

        assertThat(service.findActiveBearerToken(stale.getWorkspaceId(), IntegrationKind.GITHUB)
                        .orElseThrow()
                        .token())
                .isEqualTo("stored-meanwhile");
        assertThat(auditCount(stale)).isEqualTo(entries);
    }

    @Test
    void shouldIgnoreLateAnswersWhenTheTokenIsReplacedAndTheConnectionEndsDuringASync() {
        var original = connection();
        long workspaceId = original.getWorkspaceId();
        beginSync(original);

        assertThat(replaceToken(original, "replacement", original.fencingToken()))
                .isPresent();

        var replaced = current(original);
        assertThat(replaced.getState()).isEqualTo(ConnectionState.ACTIVE);
        assertThat(replaceToken(original, "answer-for-the-old-token", original.fencingToken()))
                .isEmpty();
        assertThat(isHeld(original, original.fencingToken())).isFalse();
        assertThat(isHeld(original, replaced.fencingToken())).isTrue();
        assertThat(service.findActiveBearerToken(workspaceId, IntegrationKind.GITHUB)
                        .orElseThrow()
                        .token())
                .isEqualTo("replacement");

        disconnect(original, "during-the-sync");

        assertThat(replaceToken(original, "answer-after-the-disconnect", replaced.fencingToken()))
                .isEmpty();
        assertThat(isHeld(original, replaced.fencingToken())).isFalse();
        assertThat(current(original).getState()).isEqualTo(ConnectionState.DISCONNECTED);
    }

    @Test
    void shouldChangeNothingWhenAnActiveConnectionConnectsAgain() {
        var original = connection();

        connectionLifecycle.connectNew(original, cause("INSTALL_BIND", "again", "Ignored"));

        var current = current(original);
        assertThat(current.fencingToken()).isEqualTo(original.fencingToken());
        assertThat(auditCount(current)).isZero();
    }

    private SyncJob beginSync(Connection connection) {
        return requests.request(
                        new SyncJobRequest(
                                connection.getWorkspaceId(),
                                connection.getId(),
                                IntegrationKind.GITHUB,
                                SyncJobType.RECONCILIATION,
                                SyncJobTrigger.MANUAL,
                                null),
                        null)
                .orElseThrow();
    }

    private void disconnect(Connection connection, String correlation) {
        connectionLifecycle.disconnect(
                connection, cause("DISCONNECT", correlation, "Disconnected"), mock(ConnectionStrategy.class));
    }

    @Test
    void shouldKeepTheRosterAndTheFirstTokenWhenAddingAGroup() {
        var original = connection();
        long workspaceId = original.getWorkspaceId();
        var group = new GitLabConfig("https://gitlab.example.test", 81L, null);
        long id = Objects.requireNonNull(in(workspaceId)
                .execute(status -> connect.addSource(workspaceId, group, "course/group", "second", "add-group")));

        assertThat(WorkspaceTestFixtures.rolesConnection(
                        workspaces.findById(workspaceId).orElseThrow()))
                .isNull();
        assertThat(activeConnections.findActive(workspaceId, id).orElseThrow().accountPath())
                .isEqualTo("course/group");
        assertThat(current(original).fencingToken()).isEqualTo(original.fencingToken());
        assertThat(connectionStatus.activeSourcePaths()).containsEntry(id, "course/group");
        assertThat(activeConnections.findActive(workspaceId)).isEmpty();
    }

    /** Two servers count their groups alone, so only the server and the ID together name a group. */
    @Test
    void shouldConnectAGroupOnceOnEachServerAlsoForTwoTokensAtOnce() throws Exception {
        long workspaceId = connection().getWorkspaceId();
        long account = Objects.requireNonNull(
                accounts.saveAndFlush(new Account("GitLab admin")).getId());
        memberships.createMembership(
                workspaces.findById(workspaceId).orElseThrow(), account, Membership.WorkspaceRole.ADMIN);
        var first = HeldTransaction.holdIn(
                in(workspaceId), jdbc, () -> addGroup(workspaceId, "https://gitlab.example.test", "first", account));

        var second = CompletableFuture.runAsync(OrganizationJobs.capture(
                () -> addGroup(workspaceId, "https://gitlab.example.test", "second", account)));
        first.commitAfter(second, () -> assertThat(second).isNotDone());

        assertThatThrownBy(() -> second.get(20, TimeUnit.SECONDS))
                .cause()
                .isInstanceOf(ResponseStatusException.class)
                .hasMessageContaining("This workspace already has a connection to this GitLab account.");
        addGroup(workspaceId, "https://gitlab.other.test", "third", account);

        assertThat(connections.findByWorkspaceId(workspaceId))
                .filteredOn(connection -> connection.getKind().equals(IntegrationKind.GITLAB))
                .extracting(Connection::getOrigin)
                .containsExactlyInAnyOrder("https://gitlab.example.test", "https://gitlab.other.test");
    }

    private void addGroup(long workspaceId, String server, String token, long account) {
        var group = new GitLabConfig(server, 81L, null);
        var confirmed = new WorkspaceTokens.Confirmed(
                server,
                "course/group",
                AccountType.ORG,
                new WorkspaceTokens.Choice(RepositorySelection.ALL, List.of()),
                workspace -> connect.addSource(workspace, group, "course/group", token, "add-" + token));
        admin.addSource(workspaceId, IntegrationKind.GITLAB, confirmed, account);
    }

    @Test
    void shouldCreateNoConnectionByTokenWithoutATokenToStore() {
        var workspace =
                workspaces.saveAndFlush(WorkspaceTestFixtures.activeWorkspace("lifecycle-" + UUID.randomUUID()));

        assertThatThrownBy(() -> in(workspace.getId())
                        .executeWithoutResult(status -> connect.addSource(
                                workspace.getId(),
                                new GitLabConfig("https://gitlab.example.test", 81L, null),
                                "course",
                                " ",
                                "blank-token")))
                .isInstanceOf(IllegalArgumentException.class);

        assertThat(connections.findByWorkspaceId(workspace.getId())).isEmpty();
    }

    private Optional<BearerTokenReplacement> replaceToken(
            Connection connection, String token, ConnectionFencingToken expected) {
        return tokens.replace(
                connection.getWorkspaceId(),
                new BearerToken(token, null),
                expected,
                cause("TOKEN_REPLACED", null, "Replaced"));
    }

    private boolean isHeld(Connection connection, ConnectionFencingToken fencingToken) {
        return Boolean.TRUE.equals(in(connection.getWorkspaceId())
                .execute(status ->
                        locks.hold(connection.getWorkspaceId(), fencingToken).isPresent()));
    }

    @Test
    void shouldMoveTheActivationWithAReconnectOnly() {
        var original = connection();
        long workspaceId = original.getWorkspaceId();
        var before = Instant.now().minusSeconds(1);

        assertThat(replaceToken(original, "replaced", current(original).fencingToken()))
                .isPresent();
        ConnectionFixtures.connect(connectionLifecycle, current(original));
        assertThat(activeConnections.findActive(workspaceId).map(ActiveConnection::since))
                .as("a new token and a connect of an active connection leave it")
                .contains(Instant.EPOCH);

        ConnectionFixtures.end(connectionLifecycle, current(original));
        assertThat(activeConnections.findActive(workspaceId))
                .as("a removed connection")
                .isEmpty();

        ConnectionFixtures.connect(connectionLifecycle, current(original));
        assertThat(activeConnections
                        .findActive(workspaceId)
                        .map(ActiveConnection::since)
                        .orElseThrow())
                .isAfter(before);
        assertThat(activeConnections.findActive(connection().getWorkspaceId()).map(ActiveConnection::since))
                .as("another workspace")
                .contains(Instant.EPOCH);
    }

    /** The erasure asks with the event of an end, and the event can arrive late. */
    @Test
    void shouldFindTheEndOfALifeOnlyUntilTheConnectionComesBack() {
        var original = connection();
        long workspaceId = original.getWorkspaceId();
        assertThat(endedConnections.find(workspaceId, original.getId()))
                .as("still active")
                .isEmpty();

        ConnectionFixtures.end(connectionLifecycle, current(original));
        var end = new ConnectionLifecycleEvent.Deactivated(
                original.getId(),
                workspaceId,
                IntegrationKind.GITHUB,
                current(original).getLifecycleGeneration(),
                true);
        assertThat(endedConnections.find(end)).isPresent();
        assertThat(endedConnections.find(connection().getWorkspaceId(), original.getId()))
                .as("another workspace")
                .isEmpty();

        ConnectionFixtures.connect(connectionLifecycle, current(original));
        assertThat(endedConnections.find(end)).as("active again").isEmpty();

        ConnectionFixtures.end(connectionLifecycle, current(original));
        assertThat(endedConnections.find(workspaceId, original.getId())).isPresent();
        assertThat(endedConnections.find(end)).as("a later life ended").isEmpty();
    }

    private Connection connection() {
        return connection(IntegrationKind.GITHUB, new GitHubPatConfig(null));
    }

    private Connection connection(IntegrationKind kind, ConnectionConfig config) {
        var workspace =
                workspaces.saveAndFlush(WorkspaceTestFixtures.activeWorkspace("lifecycle-" + UUID.randomUUID()));
        var connection = new Connection(workspace.getId(), kind, config);
        connection.setCredentials(new BearerToken("old-generation", null), credentials);
        ConnectionFixtures.reachState(connection, ConnectionState.ACTIVE);
        return connections.saveAndFlush(connection);
    }

    private long auditCount(Connection connection) {
        return Objects.requireNonNull(fixtureRows.queryForObject(
                "SELECT count(*) FROM connection_audit WHERE workspace_id = ? AND connection_id = ?",
                Long.class,
                connection.getWorkspaceId(),
                connection.getId()));
    }

    /** The reasons that the audit keeps for people, the newest first. */
    private List<@Nullable String> reasons(Connection connection) {
        return fixtureRows.queryForList(
                "SELECT detail FROM connection_audit WHERE workspace_id = ? AND connection_id = ? ORDER BY id DESC",
                String.class,
                connection.getWorkspaceId(),
                connection.getId());
    }

    private TransactionTemplate in(long workspace) {
        return fixtureSql.transactionsOf(workspace);
    }

    private Connection current(Connection connection) {
        return connections
                .findByIdAndWorkspaceId(connection.getId(), connection.getWorkspaceId())
                .orElseThrow();
    }

    private ConnectedRepository monitor(Connection connection, String suffix) {
        return monitors.saveAndFlush(connectedRepository(
                connection.getWorkspaceId(),
                WorkspaceTestFixtures.sourceId(connection.getWorkspaceId()),
                "course/" + suffix,
                suffix.equals("before") ? 1L : 2L));
    }

    private static Cause cause(String event, @Nullable String correlation, String reason) {
        return new Cause(event, "SYSTEM", null, correlation, reason);
    }
}
