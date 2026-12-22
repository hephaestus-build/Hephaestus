package de.tum.cit.aet.hephaestus.connections.connection;

import static org.assertj.core.api.Assertions.assertThat;

import de.tum.cit.aet.hephaestus.accounts.identity.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.connections.api.ApiCredentialProvider.BearerToken;
import de.tum.cit.aet.hephaestus.connections.api.ConnectionLifecycleEvent;
import de.tum.cit.aet.hephaestus.connections.api.IntegrationAttention;
import de.tum.cit.aet.hephaestus.connections.api.IntegrationAttentionChangedEvent;
import de.tum.cit.aet.hephaestus.connections.api.IntegrationState;
import de.tum.cit.aet.hephaestus.connections.outline.OutlineConfig;
import de.tum.cit.aet.hephaestus.connections.slack.connect.SlackConfig;
import de.tum.cit.aet.hephaestus.testconfig.SharedEventRecorder;
import de.tum.cit.aet.hephaestus.workspaces.AbstractWorkspaceIntegrationTest;
import de.tum.cit.aet.hephaestus.workspaces.AccountType;
import de.tum.cit.aet.hephaestus.workspaces.WorkspaceLifecycleService;
import de.tum.cit.aet.hephaestus.workspaces.WorkspaceRepository;
import java.time.Instant;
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
    private CredentialBundleConverter converter;

    @Autowired
    private ApplicationEventPublisher publisher;

    @Autowired
    private SharedEventRecorder events;

    @Autowired
    private TransactionTemplate transactions;

    @Autowired
    private WorkspaceLifecycleService workspaces;

    @Autowired
    private WorkspaceRepository workspaceRepository;

    @Test
    void shouldDeduplicateProblemsAndRecoverOnlyAnExistingIncident() {
        Connection connection = connection();
        move(connection, IntegrationState.ACTIVE);
        long workspace = connection.getWorkspaceId();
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
        long workspace = connection.getWorkspaceId();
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
        long workspace = connection.getWorkspaceId();

        attention.observeCredential(kind, workspace, "earlier", true);
        assertThat(current(connection).getAttentionProblem()).isNull();

        attention.observeCredential(kind, workspace, "stored", true);
        assertThat(current(connection).getAttentionProblem())
                .isEqualTo(IntegrationAttentionChangedEvent.Problem.CREDENTIAL_REVOKED);

        attention.observeCredential(kind, workspace, "stored", false);
        assertThat(current(connection).getAttentionProblem()).isNull();
    }

    @Test
    void shouldReportTheEndOfAConnectionThatAlreadyHadAWarning() {
        Connection connection = active(IntegrationKind.SLACK);
        long workspace = connection.getWorkspaceId();
        long id = connection.getId();
        attention.observeCredential(IntegrationKind.SLACK, workspace, "stored", true);

        attention.reportEnded(id, workspace);

        var changes =
                events.of(IntegrationAttentionChangedEvent.class, IntegrationAttentionChangedEvent::connectionId, id);
        assertThat(changes).hasSize(2).noneMatch(IntegrationAttentionChangedEvent::recovered);
        assertThat(attention.isCurrent(changes.getFirst())).isFalse();
        assertThat(attention.isCurrent(changes.getLast())).isTrue();
    }

    private Connection active(IntegrationKind kind) {
        Connection connection = connection(
                kind,
                kind == IntegrationKind.SLACK
                        ? new SlackConfig("T1", "Attention test", null)
                        : new OutlineConfig("https://wiki.example.com"));
        connection.setCredentials(new BearerToken("stored", null), converter);
        ConnectionFixtures.reachState(connection, IntegrationState.ACTIVE);
        return connections.save(connection);
    }

    @Test
    void shouldWithdrawAPendingAlertWhenTheConnectionStops() {
        Connection connection = connection();
        move(connection, IntegrationState.ACTIVE);
        var alert = refuse(connection);
        assertThat(attention.isCurrent(alert)).isTrue();

        move(connection, IntegrationState.UNINSTALLED);

        assertThat(attention.isCurrent(alert)).isFalse();
        // The proof of repository readers reads the stored problem, so only its alert ends.
        assertThat(current(connection).getAttentionProblem())
                .isEqualTo(IntegrationAttentionChangedEvent.Problem.CREDENTIAL_REVOKED);
    }

    @Test
    void shouldNotSendAnAlertThatWasReportedAfterTheConnectionStopped() {
        Connection connection = connection();
        move(connection, IntegrationState.ACTIVE);
        move(connection, IntegrationState.UNINSTALLED);

        var late = report(connection, IntegrationAttentionChangedEvent.Problem.WEBHOOK_UNAVAILABLE);

        assertThat(attention.isCurrent(late)).isFalse();
    }

    @Test
    void shouldKeepTheAlertOfAConnectionThatTheProviderEnded() {
        Connection connection = connection();
        move(connection, IntegrationState.UNINSTALLED);

        assertThat(attention.isCurrent(refuse(connection))).isTrue();
    }

    @Test
    void shouldWithdrawTheAlertOfAConnectionThatAnotherOneReplaced() {
        Connection ended = connection();
        move(ended, IntegrationState.UNINSTALLED);
        var alert = refuse(ended);
        String team = "T" + UUID.randomUUID();
        Connection replacement = connections.save(new Connection(
                ended.getWorkspaceId(), IntegrationKind.SLACK, team, new SlackConfig(team, "Replacement", null)));
        assertThat(attention.isCurrent(alert)).isTrue();

        move(replacement, IntegrationState.ACTIVE);
        assertThat(attention.isCurrent(alert)).isFalse();

        transactions.executeWithoutResult(tx -> workspaces.suspendWorkspace(workspaceRepository
                .findById(ended.getWorkspaceId())
                .orElseThrow()
                .getWorkspaceSlug()));
        assertThat(attention.isCurrent(alert)).isFalse();
    }

    private IntegrationAttentionChangedEvent refuse(Connection connection) {
        return report(connection, IntegrationAttentionChangedEvent.Problem.CREDENTIAL_REVOKED);
    }

    private IntegrationAttentionChangedEvent report(
            Connection connection, IntegrationAttentionChangedEvent.Problem problem) {
        attention.report(connection.getId(), connection.getWorkspaceId(), problem, false);
        return events.of(
                        IntegrationAttentionChangedEvent.class,
                        IntegrationAttentionChangedEvent::connectionId,
                        connection.getId())
                .getLast();
    }

    private void move(Connection connection, IntegrationState next) {
        transactions.executeWithoutResult(tx -> ConnectionFixtures.reachState(current(connection), next));
    }

    private Connection current(Connection connection) {
        return connections
                .findByIdAndWorkspaceId(connection.getId(), connection.getWorkspaceId())
                .orElseThrow();
    }

    private Connection connection() {
        return connection(IntegrationKind.SLACK, new SlackConfig("T1", "Attention test", null));
    }

    private Connection connection(IntegrationKind kind, ConnectionConfig config) {
        String suffix = UUID.randomUUID().toString();
        var owner = persistUser("attention-" + suffix);
        var workspace =
                createWorkspace("attention-" + suffix, "Attention test", "attention-org", AccountType.ORG, owner);
        return connections.save(new Connection(workspace.getId(), kind, "T" + suffix, config));
    }
}
