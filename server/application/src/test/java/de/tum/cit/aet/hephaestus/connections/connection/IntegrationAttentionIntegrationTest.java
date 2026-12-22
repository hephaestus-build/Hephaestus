package de.tum.cit.aet.hephaestus.connections.connection;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.tuple;

import de.tum.cit.aet.hephaestus.accounts.identity.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.connections.events.ConnectionLifecycleEvent;
import de.tum.cit.aet.hephaestus.connections.events.IntegrationAttentionChangedEvent;
import de.tum.cit.aet.hephaestus.connections.spi.IntegrationAttention;
import de.tum.cit.aet.hephaestus.connections.spi.IntegrationState;
import de.tum.cit.aet.hephaestus.testconfig.SharedEventRecorder;
import de.tum.cit.aet.hephaestus.workspaces.AbstractWorkspaceIntegrationTest;
import de.tum.cit.aet.hephaestus.workspaces.AccountType;
import java.time.Instant;
import java.util.Set;
import java.util.UUID;
import org.junit.jupiter.api.Test;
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

    @Test
    void shouldWithdrawAPendingAlertWhenTheConnectionIsDisconnected() {
        Connection connection = connection();
        long workspace = connection.getWorkspace().getId();
        long id = connection.getId();
        attention.report(id, workspace, IntegrationAttentionChangedEvent.Problem.CREDENTIAL_EXPIRING, false);

        transactions.executeWithoutResult(tx -> connections
                .findByIdAndWorkspaceId(id, workspace)
                .orElseThrow()
                .transitionTo(IntegrationState.UNINSTALLED, "ADMIN_DISCONNECT", null));

        // Slack reports a refused credential right after its own disconnect, and that alert must still go out.
        attention.report(id, workspace, IntegrationAttentionChangedEvent.Problem.CREDENTIAL_REVOKED, false);
        assertThat(events.of(
                        IntegrationAttentionChangedEvent.class, IntegrationAttentionChangedEvent::connectionId, id))
                .extracting(IntegrationAttentionChangedEvent::problem, attention::isCurrent)
                .containsExactly(
                        tuple(IntegrationAttentionChangedEvent.Problem.CREDENTIAL_EXPIRING, false),
                        tuple(IntegrationAttentionChangedEvent.Problem.CREDENTIAL_REVOKED, true));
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
