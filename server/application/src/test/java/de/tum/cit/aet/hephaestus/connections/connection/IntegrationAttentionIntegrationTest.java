package de.tum.cit.aet.hephaestus.connections.connection;

import static org.assertj.core.api.Assertions.assertThat;

import de.tum.cit.aet.hephaestus.accounts.identity.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.connections.events.ConnectionLifecycleEvent;
import de.tum.cit.aet.hephaestus.connections.events.IntegrationAttentionChangedEvent;
import de.tum.cit.aet.hephaestus.connections.spi.IntegrationAttention;
import de.tum.cit.aet.hephaestus.connections.spi.IntegrationState;
import de.tum.cit.aet.hephaestus.testconfig.SharedEventRecorder;
import de.tum.cit.aet.hephaestus.workspaces.AbstractWorkspaceIntegrationTest;
import de.tum.cit.aet.hephaestus.workspaces.AccountType;
import de.tum.cit.aet.hephaestus.workspaces.WorkspaceLifecycleService;
import java.time.Instant;
import java.util.Set;
import java.util.UUID;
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
        String suffix = UUID.randomUUID().toString();
        var owner = persistUser("attention-" + suffix);
        var workspace =
                createWorkspace("attention-" + suffix, "Attention test", "attention-org", AccountType.ORG, owner);
        return connections.save(new Connection(
                workspace,
                IntegrationKind.SLACK,
                "T" + suffix,
                new ConnectionConfig.SlackConfig("T" + suffix, "Attention test", null, Set.of())));
    }
}
