package de.tum.cit.aet.hephaestus.connections.connection;

import de.tum.cit.aet.hephaestus.accounts.identity.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.connections.events.ConnectionCredentialsReplacedEvent;
import de.tum.cit.aet.hephaestus.connections.events.ConnectionLifecycleEvent;
import de.tum.cit.aet.hephaestus.connections.events.IntegrationAttentionChangedEvent;
import de.tum.cit.aet.hephaestus.connections.spi.IntegrationAttention;
import de.tum.cit.aet.hephaestus.connections.spi.IntegrationState;
import de.tum.cit.aet.hephaestus.platform.tenancy.WorkspaceAgnostic;
import jakarta.persistence.EntityManager;
import jakarta.persistence.PersistenceContext;
import java.time.Clock;
import java.util.Locale;
import java.util.Objects;
import java.util.Set;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.jspecify.annotations.Nullable;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.context.event.EventListener;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

@Service
@RequiredArgsConstructor
@Slf4j
@WorkspaceAgnostic("Each connection lookup includes its owning workspace")
public class IntegrationAttentionService implements IntegrationAttention {
    @PersistenceContext
    private @Nullable EntityManager entityManager;

    private final ConnectionRepository connections;
    private final ConnectionService connectionService;
    private final ApplicationEventPublisher events;
    private final Clock clock;

    @Override
    @Transactional
    public void report(
            long connectionId, long workspaceId, IntegrationAttentionChangedEvent.Problem problem, boolean recovered) {
        recordChange(connectionId, workspaceId, problem, recovered);
    }

    @Override
    @Transactional
    public void reportEnded(long connectionId, long workspaceId) {
        connections.acquireLifecycleLock(connectionId, workspaceId);
        connections
                .findByIdAndWorkspaceId(connectionId, workspaceId)
                .ifPresent(connection -> change(
                        connection, workspaceId, IntegrationAttentionChangedEvent.Problem.CREDENTIAL_REVOKED, false));
    }

    @Override
    @Transactional
    public void reportUnlessOther(
            long connectionId, long workspaceId, IntegrationAttentionChangedEvent.Problem problem, boolean recovered) {
        connections.acquireLifecycleLock(connectionId, workspaceId);
        var current = connections
                .findByIdAndWorkspaceId(connectionId, workspaceId)
                .map(Connection::getAttentionProblem)
                .orElse(null);
        if (!recovered && current != null && current != problem) return;
        recordChange(connectionId, workspaceId, problem, recovered);
    }

    @Override
    @Transactional
    public void observeCredential(IntegrationKind kind, long workspaceId, String token, boolean refused) {
        connectionService.findActive(workspaceId, kind).ifPresent(connection -> {
            if (refused
                    ? connection.getAttentionProblem() == IntegrationAttentionChangedEvent.Problem.CREDENTIAL_REVOKED
                    : connection.getAttentionProblem() != IntegrationAttentionChangedEvent.Problem.CREDENTIAL_REVOKED) {
                return;
            }
            connections.acquireLifecycleLock(connection.getId(), workspaceId);
            Objects.requireNonNull(entityManager).refresh(connection);
            if (connectionService
                    .findActiveBearerToken(workspaceId, kind)
                    .filter(current -> current.token().equals(token))
                    .isEmpty()) {
                return;
            }
            recordChange(
                    connection.getId(),
                    workspaceId,
                    IntegrationAttentionChangedEvent.Problem.CREDENTIAL_REVOKED,
                    !refused);
        });
    }

    private void recordChange(
            long connectionId, long workspaceId, IntegrationAttentionChangedEvent.Problem problem, boolean recovered) {
        connections.acquireLifecycleLock(connectionId, workspaceId);
        connections.findByIdAndWorkspaceId(connectionId, workspaceId).ifPresent(connection -> {
            if (recovered ? connection.getAttentionProblem() != problem : connection.getAttentionProblem() == problem) {
                return;
            }
            change(connection, workspaceId, problem, recovered);
        });
    }

    private void change(
            Connection connection,
            long workspaceId,
            IntegrationAttentionChangedEvent.Problem problem,
            boolean recovered) {
        long connectionId = connection.getId();
        connection.changeAttention(recovered ? null : problem);
        if (problem == IntegrationAttentionChangedEvent.Problem.CREDENTIAL_REVOKED) {
            if (recovered) {
                log.info(
                        "Integration credential accepted again: workspaceId={}, connectionId={}, kind={}",
                        workspaceId,
                        connectionId,
                        connection.getKind());
            } else {
                log.atWarn()
                        .addKeyValue("event.name", "integration.credential.refused")
                        .addKeyValue(
                                "integration.kind", connection.getKind().name().toLowerCase(Locale.ROOT))
                        .addKeyValue("workspace.id", workspaceId)
                        .log(
                                "Integration credential refused: workspaceId={}, connectionId={}, kind={}",
                                workspaceId,
                                connectionId,
                                connection.getKind());
            }
        }
        events.publishEvent(new IntegrationAttentionChangedEvent(
                connectionId,
                workspaceId,
                connection.getKind(),
                problem,
                recovered,
                connection.getAttentionRevision(),
                clock.instant()));
    }

    // This state change must join activation before notification fan-out registers its before-commit callback.
    @EventListener
    @Transactional(propagation = Propagation.MANDATORY)
    public void onActivated(ConnectionLifecycleEvent.Activated event) {
        connections
                .findByIdAndWorkspaceId(event.connectionId(), event.workspaceId())
                .ifPresent(connection -> {
                    var problem = connection.getAttentionProblem();
                    if (problem != null) {
                        recordChange(event.connectionId(), event.workspaceId(), problem, true);
                    }
                });
    }

    @EventListener
    @Transactional(propagation = Propagation.MANDATORY)
    public void onCredentialsReplaced(ConnectionCredentialsReplacedEvent event) {
        connections
                .findByIdAndWorkspaceId(event.connectionId(), event.workspaceId())
                .ifPresent(connection -> {
                    var problem = connection.getAttentionProblem();
                    if (problem == IntegrationAttentionChangedEvent.Problem.CREDENTIAL_REVOKED
                            || problem == IntegrationAttentionChangedEvent.Problem.CREDENTIAL_EXPIRING) {
                        recordChange(event.connectionId(), event.workspaceId(), problem, true);
                    }
                });
    }

    @Override
    @Transactional(readOnly = true)
    public boolean isCurrent(IntegrationAttentionChangedEvent event) {
        return connections
                .findByIdAndWorkspaceId(event.connectionId(), event.workspaceId())
                .filter(connection -> connection.getAttentionRevision() == event.revision())
                .filter(connection -> event.recovered()
                        ? connection.getAttentionProblem() == null
                        : connection.getAttentionProblem() == event.problem())
                .filter(connection -> offersRepair(connection, event.workspaceId()))
                .isPresent();
    }

    /** Delivery asks again, because a report can also arrive after its connection stopped. */
    private boolean offersRepair(Connection connection, long workspaceId) {
        return switch (connection.getState()) {
            case PENDING, ACTIVE -> true;
            case SUSPENDED -> false;
            // Slack reports a removed app after its connection ended. A connection to another team answers that alert.
            case UNINSTALLED ->
                connection.getAttentionProblem() == IntegrationAttentionChangedEvent.Problem.CREDENTIAL_REVOKED
                        && !connections.existsByWorkspaceIdAndKindAndStateIn(
                                workspaceId,
                                connection.getKind(),
                                Set.of(IntegrationState.ACTIVE, IntegrationState.SUSPENDED));
        };
    }
}
