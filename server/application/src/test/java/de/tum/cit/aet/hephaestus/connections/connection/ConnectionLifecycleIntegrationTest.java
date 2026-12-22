package de.tum.cit.aet.hephaestus.connections.connection;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;

import de.tum.cit.aet.hephaestus.accounts.identity.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.connections.api.ApiCredentialProvider.BearerToken;
import de.tum.cit.aet.hephaestus.connections.api.ConnectionGrant;
import de.tum.cit.aet.hephaestus.connections.api.ConnectionGrants;
import de.tum.cit.aet.hephaestus.connections.api.IntegrationState;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionLifecycle.TransitionRequest;
import de.tum.cit.aet.hephaestus.connections.provider.ConnectionStrategy;
import de.tum.cit.aet.hephaestus.testconfig.BaseIntegrationTest;
import de.tum.cit.aet.hephaestus.testconfig.HeldTransaction;
import de.tum.cit.aet.hephaestus.testconfig.WorkspaceTestFixtures;
import de.tum.cit.aet.hephaestus.work.sync.SyncJobRequest;
import de.tum.cit.aet.hephaestus.work.sync.SyncJobService;
import de.tum.cit.aet.hephaestus.work.sync.SyncJobTrigger;
import de.tum.cit.aet.hephaestus.work.sync.SyncJobType;
import de.tum.cit.aet.hephaestus.workspaces.RepositoryToMonitor;
import de.tum.cit.aet.hephaestus.workspaces.RepositoryToMonitorRepository;
import de.tum.cit.aet.hephaestus.workspaces.WorkspaceRepository;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.NullSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

class ConnectionLifecycleIntegrationTest extends BaseIntegrationTest {
    @Autowired
    private WorkspaceRepository workspaces;

    @Autowired
    private ConnectionRepository connections;

    @Autowired
    private JdbcTemplate jdbc;

    @Autowired
    private ConnectionService service;

    @Autowired
    private ConnectionLifecycle connectionLifecycle;

    @Autowired
    private ReplaceToken tokens;

    @Autowired
    private RepositoryToMonitorRepository monitors;

    @Autowired
    private PlatformTransactionManager transactions;

    @Autowired
    private CredentialBundleConverter credentials;

    @Autowired
    private ConnectionGrants grants;

    @Autowired
    private SyncJobService jobs;

    @Test
    void shouldRejectAnUnverifiedRevivalWithoutChangingTheConnectionOrItsAudit() {
        var original = connection();
        var stopped = connectionLifecycle.transition(
                original,
                request(
                        IntegrationState.UNINSTALLED,
                        "UNINSTALL",
                        UUID.randomUUID().toString(),
                        "Disconnected"));
        long generation = stopped.getLifecycleGeneration();
        long credentialGeneration = stopped.getCredentialsGeneration();
        assertThatThrownBy(() -> connectionLifecycle.transition(
                        stopped,
                        request(
                                IntegrationState.ACTIVE,
                                "REVIVE",
                                UUID.randomUUID().toString(),
                                "Invalid")))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("cannot change from");
        var current = current(stopped);
        assertThat(current.getState()).isEqualTo(IntegrationState.UNINSTALLED);
        assertThat(current.getLifecycleGeneration()).isEqualTo(generation);
        assertThat(current.getCredentialsGeneration()).isEqualTo(credentialGeneration);
        assertThat(current.getCredentialsEncrypted()).isNull();
        assertThat(current.getStateReason()).isEqualTo("Disconnected");
        assertThat(auditCount(current)).isEqualTo(1);
    }

    @ParameterizedTest
    @NullSource
    @ValueSource(strings = "delivery-1")
    void shouldNotEraseTheReconnectedGenerationWhenADisconnectIsReplayed(@Nullable String correlation) {
        var original = connection();
        var oldMonitor = monitor(original, "before");
        var calls = new AtomicInteger();
        var disconnect = request(IntegrationState.UNINSTALLED, "DISCONNECT", correlation, "Disconnected");
        var stopped = connectionLifecycle.disconnectForErasure(original, disconnect, () -> {
            calls.incrementAndGet();
            monitors.deleteById(oldMonitor.getId());
        });
        assertThat(monitors.existsById(oldMonitor.getId())).isFalse();
        var active = Objects.requireNonNull(new TransactionTemplate(transactions).execute(status -> {
            var row = current(stopped);
            row.setCredentials(new BearerToken("new-generation", null), credentials);
            return connectionLifecycle.transition(
                    row,
                    request(
                            IntegrationState.ACTIVE,
                            "INITIATE",
                            UUID.randomUUID().toString(),
                            "Connected again"));
        }));
        assertThat(active.getId()).isEqualTo(original.getId());
        assertThat(active.getLifecycleGeneration()).isEqualTo(original.getLifecycleGeneration() + 2);
        var replacementMonitor = monitor(active, "after");
        long generation = active.getLifecycleGeneration();
        long credentialGeneration = active.getCredentialsGeneration();
        var replay = connectionLifecycle.disconnectForErasure(active, disconnect, () -> {
            calls.incrementAndGet();
            monitors.deleteById(replacementMonitor.getId());
        });
        assertThat(replay.getState()).isEqualTo(IntegrationState.ACTIVE);
        assertThat(current(active).getState()).isEqualTo(IntegrationState.ACTIVE);
        assertThat(current(active).getLifecycleGeneration()).isEqualTo(generation);
        assertThat(current(active).getCredentialsGeneration()).isEqualTo(credentialGeneration);
        assertThat(current(active).getStateReason()).isEqualTo("Connected again");
        assertThat(service.findActiveBearerToken(active.getWorkspace().getId(), IntegrationKind.GITHUB)
                        .orElseThrow()
                        .token())
                .isEqualTo("new-generation");
        assertThat(monitors.existsById(replacementMonitor.getId())).isTrue();
        assertThat(calls).hasValue(1);
        assertThat(auditCount(active)).isEqualTo(2);
    }

    @Test
    void shouldKeepTheReasonGenerationAndAuditWhenTheSameStateIsRequestedAgain() {
        var original = connection();
        var stopped = connectionLifecycle.transition(
                original, request(IntegrationState.UNINSTALLED, "UNINSTALL", "first", "Disconnected"));
        var repeated = connectionLifecycle.transition(
                stopped, request(IntegrationState.UNINSTALLED, "UNINSTALL", "different", "Ignored"));
        var current = current(repeated);
        assertThat(current.getStateReason()).isEqualTo("Disconnected");
        assertThat(current.getLifecycleGeneration()).isEqualTo(stopped.getLifecycleGeneration());
        assertThat(auditCount(current)).isEqualTo(1);
    }

    @Test
    void shouldStoreNoTokenWhenADisconnectCommitsWhileItsReplacementWaits() throws Exception {
        var original = connection();
        var disconnect = HeldTransaction.holdIn(
                new TransactionTemplate(transactions), jdbc, () -> disconnect(original, "disconnect-first"));

        var replacement = CompletableFuture.supplyAsync(() -> replaceToken(original, "too-late", null));
        disconnect.commitAfter(replacement, () -> assertThat(replacement).isNotDone());

        assertThat(replacement.get(20, TimeUnit.SECONDS)).isEmpty();
        assertThat(current(original).getState()).isEqualTo(IntegrationState.UNINSTALLED);
        assertThat(current(original).getCredentialsGeneration()).isEqualTo(original.getCredentialsGeneration() + 1);
    }

    @Test
    void shouldEndTheReplacedCredentialWhenADisconnectWaitsForItsReplacement() throws Exception {
        var original = connection();
        var replacement = HeldTransaction.holdIn(
                new TransactionTemplate(transactions),
                jdbc,
                () -> assertThat(replaceToken(original, "replacement", null)).isPresent());

        var disconnect = CompletableFuture.runAsync(() -> disconnect(original, "disconnect-second"));
        replacement.commitAfter(disconnect, () -> assertThat(disconnect).isNotDone());

        disconnect.get(20, TimeUnit.SECONDS);
        assertThat(current(original).getState()).isEqualTo(IntegrationState.UNINSTALLED);
        assertThat(current(original).getCredentialsGeneration()).isEqualTo(original.getCredentialsGeneration() + 2);
    }

    @Test
    void shouldIgnoreLateAnswersWhenTheTokenIsReplacedAndTheConnectionEndsDuringASync() {
        var original = connection();
        long workspaceId = original.getWorkspace().getId();
        var sync = jobs.beginJob(new SyncJobRequest(
                workspaceId,
                original.getId(),
                IntegrationKind.GITHUB,
                SyncJobType.RECONCILIATION,
                SyncJobTrigger.MANUAL,
                null));

        assertThat(replaceToken(original, "replacement", null)).isPresent();
        assertThatThrownBy(() -> disconnect(original, "during-the-sync")).isInstanceOf(ConnectionBusyException.class);

        var replaced = current(original);
        assertThat(replaced.getState()).isEqualTo(IntegrationState.ACTIVE);
        assertThat(replaceToken(original, "answer-for-the-old-token", original.grant()))
                .isEmpty();
        assertThat(isHeld(original, original.grant())).isFalse();
        assertThat(isHeld(original, replaced.grant())).isTrue();
        assertThat(service.findActiveBearerToken(workspaceId, IntegrationKind.GITHUB)
                        .orElseThrow()
                        .token())
                .isEqualTo("replacement");

        jobs.failStarted(sync, "Cancelled for the disconnect");
        disconnect(original, "after-the-sync");

        assertThat(replaceToken(original, "answer-after-the-disconnect", replaced.grant()))
                .isEmpty();
        assertThat(isHeld(original, replaced.grant())).isFalse();
        assertThat(current(original).getState()).isEqualTo(IntegrationState.UNINSTALLED);
    }

    private void disconnect(Connection connection, String correlation) {
        connectionLifecycle.disconnect(
                connection,
                request(IntegrationState.UNINSTALLED, "DISCONNECT", correlation, "Disconnected"),
                mock(ConnectionStrategy.class));
    }

    private Optional<BearerTokenReplacement> replaceToken(
            Connection connection, String token, @Nullable ConnectionGrant expected) {
        return tokens.replace(
                connection.getWorkspace().getId(), IntegrationKind.GITHUB, new BearerToken(token, null), expected);
    }

    private boolean isHeld(Connection connection, ConnectionGrant grant) {
        return Boolean.TRUE.equals(new TransactionTemplate(transactions)
                .execute(status ->
                        grants.hold(connection.getWorkspace().getId(), grant).isPresent()));
    }

    private Connection connection() {
        var workspace =
                workspaces.saveAndFlush(WorkspaceTestFixtures.activeWorkspace("lifecycle-" + UUID.randomUUID()));
        var connection = new Connection(
                workspace,
                IntegrationKind.GITHUB,
                "pat",
                new ConnectionConfig.GitHubPatConfig("course", null, Set.of()));
        connection.setCredentials(new BearerToken("old-generation", null), credentials);
        ConnectionFixtures.reachState(connection, IntegrationState.ACTIVE);
        return connections.saveAndFlush(connection);
    }

    private long auditCount(Connection connection) {
        return Objects.requireNonNull(jdbc.queryForObject(
                "SELECT count(*) FROM connection_audit WHERE workspace_id = ? AND connection_id = ?",
                Long.class,
                connection.getWorkspace().getId(),
                connection.getId()));
    }

    private Connection current(Connection connection) {
        return connections
                .findByIdAndWorkspaceId(
                        connection.getId(), connection.getWorkspace().getId())
                .orElseThrow();
    }

    private RepositoryToMonitor monitor(Connection connection, String suffix) {
        var monitor = new RepositoryToMonitor();
        monitor.setWorkspace(connection.getWorkspace());
        monitor.setNameWithOwner("course/" + suffix);
        monitor.setNativeId(suffix.equals("before") ? 1L : 2L);
        return monitors.saveAndFlush(monitor);
    }

    private static TransitionRequest request(
            IntegrationState next, String event, @Nullable String correlation, String reason) {
        return new TransitionRequest(next, event, "SYSTEM", null, correlation, reason);
    }
}
