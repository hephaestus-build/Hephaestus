package de.tum.cit.aet.hephaestus.connections.connection;

import static org.assertj.core.api.Assertions.assertThat;

import de.tum.cit.aet.hephaestus.accounts.identity.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionService.TransitionRequest;
import de.tum.cit.aet.hephaestus.connections.events.ConnectionLifecycleEvent;
import de.tum.cit.aet.hephaestus.connections.events.IntegrationAttentionChangedEvent;
import de.tum.cit.aet.hephaestus.connections.spi.ApiCredentialProvider.BearerToken;
import de.tum.cit.aet.hephaestus.connections.spi.IntegrationAttention;
import de.tum.cit.aet.hephaestus.connections.spi.IntegrationState;
import de.tum.cit.aet.hephaestus.testconfig.SharedEventRecorder;
import de.tum.cit.aet.hephaestus.workspaces.AbstractWorkspaceIntegrationTest;
import de.tum.cit.aet.hephaestus.workspaces.AccountType;
import de.tum.cit.aet.hephaestus.workspaces.WorkspaceLifecycleService;
import java.time.Instant;
import java.util.Set;
import java.util.UUID;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.transaction.support.TransactionTemplate;

class IntegrationAttentionIntegrationTest extends AbstractWorkspaceIntegrationTest {
    @Autowired
    private IntegrationAttention attention;

    @Autowired
    private ConnectionRepository connections;

    @Autowired
    private ConnectionService connectionService;

    @Autowired
    private CredentialBundleConverter converter;

    @Autowired
    private ApplicationEventPublisher publisher;

    @Autowired
    private SharedEventRecorder events;

    @Autowired
    private TransactionTemplate transactions;

    @Autowired
    private WorkspaceLifecycleService workspaces;

    @Test
    void shouldDeduplicateProblemsAndRecoverOnlyAnExistingIncident() {
        Connection connection = connection();
        long workspace = connection.getWorkspace().getId();
        long id = connection.getId();
        var problem = IntegrationAttentionChangedEvent.Problem.CREDENTIAL_REVOKED;
        attention.report(id, workspace, problem, true);
        attention.report(id, workspace, problem, false);
        attention.report(id, workspace, problem, false);
        var changes =
                events.of(IntegrationAttentionChangedEvent.class, IntegrationAttentionChangedEvent::connectionId, id);
        assertThat(changes).hasSize(1);
        assertThat(changes.getFirst().recovered()).isFalse();
        assertThat(attention.isCurrent(changes.getFirst())).isTrue();

        transactions.executeWithoutResult(tx ->
                publisher.publishEvent(new ConnectionLifecycleEvent.Activated(id, workspace, IntegrationKind.SLACK)));
        var recovered = events.stream(
                        IntegrationAttentionChangedEvent.class, IntegrationAttentionChangedEvent::connectionId, id)
                .filter(IntegrationAttentionChangedEvent::recovered)
                .toList();
        assertThat(recovered).hasSize(1);
        assertThat(attention.isCurrent(changes.getFirst())).isFalse();
        assertThat(attention.isCurrent(recovered.getFirst())).isTrue();
    }

    @Test
    void shouldNotReadAnotherWorkspaceOrPersistARolledBackIncident() {
        Connection connection = connection();
        long workspace = connection.getWorkspace().getId();
        long id = connection.getId();
        assertThat(attention.isCurrent(new IntegrationAttentionChangedEvent(
                        id,
                        workspace + 1000000,
                        IntegrationKind.SLACK,
                        IntegrationAttentionChangedEvent.Problem.CREDENTIAL_REVOKED,
                        false,
                        0L,
                        Instant.now())))
                .isFalse();
        assertThat(connections
                        .findByIdAndWorkspaceId(id, workspace)
                        .orElseThrow()
                        .getAttentionRevision())
                .isZero();
        transactions.executeWithoutResult(tx -> {
            attention.report(id, workspace, IntegrationAttentionChangedEvent.Problem.CREDENTIAL_REVOKED, false);
            tx.setRollbackOnly();
        });
        assertThat(connections
                        .findByIdAndWorkspaceId(id, workspace)
                        .orElseThrow()
                        .getAttentionProblem())
                .isNull();
        var change = events.stream(
                        IntegrationAttentionChangedEvent.class, IntegrationAttentionChangedEvent::connectionId, id)
                .findFirst()
                .orElseThrow();
        assertThat(attention.isCurrent(change)).isFalse();
    }

    @ParameterizedTest
    @EnumSource(
            value = IntegrationKind.class,
            names = {"SLACK", "OUTLINE"})
    void shouldWarnAboutTheStoredTokenOnlyAndClearWhenTheProviderAcceptsIt(IntegrationKind kind) {
        Connection connection = active(kind);
        long workspace = connection.getWorkspace().getId();

        attention.observeCredential(kind, workspace, "earlier", true);
        assertThat(problem(connection)).isNull();

        attention.observeCredential(kind, workspace, "stored", true);
        assertThat(problem(connection)).isEqualTo(IntegrationAttentionChangedEvent.Problem.CREDENTIAL_REVOKED);

        attention.observeCredential(kind, workspace, "stored", false);
        assertThat(problem(connection)).isNull();
    }

    @Test
    void shouldReportTheEndOfAConnectionThatAlreadyHadAWarning() {
        Connection connection = active(IntegrationKind.SLACK);
        long workspace = connection.getWorkspace().getId();
        long id = connection.getId();
        attention.observeCredential(IntegrationKind.SLACK, workspace, "stored", true);

        attention.reportEnded(id, workspace);

        var changes =
                events.of(IntegrationAttentionChangedEvent.class, IntegrationAttentionChangedEvent::connectionId, id);
        assertThat(changes).hasSize(2).noneMatch(IntegrationAttentionChangedEvent::recovered);
        assertThat(attention.isCurrent(changes.getFirst())).isFalse();
        assertThat(attention.isCurrent(changes.getLast())).isTrue();
    }

    @Test
    void shouldWithdrawAWaitingWarningWithoutARecoveryWhenAnAdminDisconnects() {
        Connection connection = active(IntegrationKind.SLACK);
        long workspace = connection.getWorkspace().getId();
        long id = connection.getId();
        attention.observeCredential(IntegrationKind.SLACK, workspace, "stored", true);

        connectionService.transition(
                connection,
                TransitionRequest.byAccount(
                        IntegrationState.UNINSTALLED,
                        "DISCONNECT",
                        "ADMIN",
                        null,
                        UUID.randomUUID().toString(),
                        null));

        var changes =
                events.of(IntegrationAttentionChangedEvent.class, IntegrationAttentionChangedEvent::connectionId, id);
        assertThat(changes).hasSize(1);
        assertThat(attention.isCurrent(changes.getFirst())).isFalse();
    }

    private IntegrationAttentionChangedEvent.@Nullable Problem problem(Connection connection) {
        return connections
                .findByIdAndWorkspaceId(
                        connection.getId(), connection.getWorkspace().getId())
                .orElseThrow()
                .getAttentionProblem();
    }

    private Connection active(IntegrationKind kind) {
        Connection connection = connection(
                kind,
                kind == IntegrationKind.SLACK
                        ? new ConnectionConfig.SlackConfig("T1", "Attention test", null, Set.of())
                        : new ConnectionConfig.OutlineConfig("https://wiki.example.com", null, null, Set.of()));
        connection.setCredentials(new BearerToken("stored", null), converter);
        ConnectionFixtures.reachState(connection, IntegrationState.ACTIVE);
        return connections.save(connection);
    }

    @ParameterizedTest
    @EnumSource(names = {"SUSPENDED", "UNINSTALLED"})
    void shouldWithdrawAPendingAlertWhenTheConnectionStops(IntegrationState stopped) {
        Connection connection = connection();
        move(connection, IntegrationState.ACTIVE, "INITIATE");
        var alert = refuse(connection);
        assertThat(attention.isCurrent(alert)).isTrue();

        move(connection, stopped, "ADMIN_STOP");

        assertThat(attention.isCurrent(alert)).isFalse();
        // The proof of repository readers reads the stored problem, so only its alert ends.
        assertThat(current(connection).getAttentionProblem())
                .isEqualTo(IntegrationAttentionChangedEvent.Problem.CREDENTIAL_REVOKED);
    }

    @ParameterizedTest
    @EnumSource(names = {"SUSPENDED", "UNINSTALLED"})
    void shouldNotSendAnAlertThatWasReportedAfterTheConnectionStopped(IntegrationState stopped) {
        Connection connection = connection();
        move(connection, IntegrationState.ACTIVE, "INITIATE");
        move(connection, stopped, "ADMIN_STOP");

        var late = report(connection, IntegrationAttentionChangedEvent.Problem.WEBHOOK_UNAVAILABLE);

        assertThat(attention.isCurrent(late)).isFalse();
    }

    @Test
    void shouldKeepTheAlertOfAConnectionThatTheProviderEnded() {
        Connection connection = connection();
        move(connection, IntegrationState.UNINSTALLED, "TOKENS_REVOKED");

        assertThat(attention.isCurrent(refuse(connection))).isTrue();
    }

    @Test
    void shouldWithdrawTheAlertOfAConnectionThatAnotherOneReplaced() {
        Connection ended = connection();
        move(ended, IntegrationState.UNINSTALLED, "TOKENS_REVOKED");
        var alert = refuse(ended);
        String team = "T" + UUID.randomUUID();
        Connection replacement = connections.save(new Connection(
                ended.getWorkspace(),
                IntegrationKind.SLACK,
                team,
                new ConnectionConfig.SlackConfig(team, "Replacement", null, Set.of())));
        assertThat(attention.isCurrent(alert)).isTrue();

        move(replacement, IntegrationState.ACTIVE, "OAUTH_COMPLETE");
        assertThat(attention.isCurrent(alert)).isFalse();

        transactions.executeWithoutResult(
                tx -> workspaces.suspendWorkspace(current(ended).getWorkspace().getWorkspaceSlug()));
        assertThat(attention.isCurrent(alert)).isFalse();

        move(replacement, IntegrationState.SUSPENDED, "ADMIN_STOP");
        assertThat(attention.isCurrent(alert)).isFalse();
    }

    private IntegrationAttentionChangedEvent refuse(Connection connection) {
        return report(connection, IntegrationAttentionChangedEvent.Problem.CREDENTIAL_REVOKED);
    }

    private IntegrationAttentionChangedEvent report(
            Connection connection, IntegrationAttentionChangedEvent.Problem problem) {
        attention.report(connection.getId(), connection.getWorkspace().getId(), problem, false);
        return events.of(
                        IntegrationAttentionChangedEvent.class,
                        IntegrationAttentionChangedEvent::connectionId,
                        connection.getId())
                .getLast();
    }

    private void move(Connection connection, IntegrationState next, String event) {
        transactions.executeWithoutResult(tx -> current(connection).transitionTo(next, event, null));
    }

    private Connection current(Connection connection) {
        return connections
                .findByIdAndWorkspaceId(
                        connection.getId(), connection.getWorkspace().getId())
                .orElseThrow();
    }

    private Connection connection() {
        return connection(
                IntegrationKind.SLACK, new ConnectionConfig.SlackConfig("T1", "Attention test", null, Set.of()));
    }

    private Connection connection(IntegrationKind kind, ConnectionConfig config) {
        String suffix = UUID.randomUUID().toString();
        var owner = persistUser("attention-" + suffix);
        var workspace =
                createWorkspace("attention-" + suffix, "Attention test", "attention-org", AccountType.ORG, owner);
        return connections.save(new Connection(workspace, kind, "T" + suffix, config));
    }
}
