package de.tum.cit.aet.hephaestus.connections.connection;

import de.tum.cit.aet.hephaestus.connections.connection.ConnectionLifecycle.Cause;
import de.tum.cit.aet.hephaestus.connections.connection.audit.ConnectionAudit;
import de.tum.cit.aet.hephaestus.connections.connection.audit.ConnectionAuditRepository;
import java.util.Objects;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/** The one place that writes the history of a connection, always in the transaction of the change that it records. */
@Service
@RequiredArgsConstructor
public class ConnectionChangeLogWriter implements ConnectionChangeLog {
    private final ConnectionRepository connectionRepository;
    private final ConnectionAuditRepository auditRepository;

    /** Holds the scoped lifecycle row for the rest of the caller's write transaction. */
    @Transactional(propagation = Propagation.MANDATORY)
    public void holdLifecycleLock(long workspaceId, long connectionId) {
        connectionRepository.acquireLifecycleLock(connectionId, workspaceId);
    }

    /** Records the change that {@code cause} names, in the transaction that makes it. */
    @Transactional(propagation = Propagation.MANDATORY)
    public void record(Connection connection, @Nullable ConnectionState from, ConnectionState to, Cause cause) {
        save(connection, from, to, cause);
    }

    @Override
    @Transactional(propagation = Propagation.MANDATORY)
    public void recordAdministrativeChange(
            long workspaceId,
            long connectionId,
            String eventType,
            long actorAccountId,
            String correlationId,
            String detail) {
        saveInPresentState(
                workspaceId, connectionId, Cause.byAccount(eventType, "ADMIN", actorAccountId, correlationId, detail));
    }

    /** Records a provider outcome that no administrator caused, in the transaction that decided it. */
    @Transactional(propagation = Propagation.MANDATORY)
    public void recordSystemEvent(long workspaceId, long connectionId, String eventType, String detail) {
        saveInPresentState(
                workspaceId,
                connectionId,
                new Cause(eventType, "SYSTEM", null, UUID.randomUUID().toString(), detail));
    }

    private void saveInPresentState(long workspaceId, long connectionId, Cause cause) {
        Connection connection = connectionRepository
                .findByIdAndWorkspaceId(connectionId, workspaceId)
                .orElseThrow();
        save(connection, connection.getState(), connection.getState(), cause);
    }

    private void save(Connection connection, @Nullable ConnectionState from, ConnectionState to, Cause cause) {
        var entry = new ConnectionAudit(
                connection.getWorkspaceId(),
                Objects.requireNonNull(connection.getId()),
                cause.eventType(),
                from == null ? null : from.name(),
                to.name(),
                cause.actorKind(),
                cause.actorRef(),
                cause.correlationId(),
                cause.detail());
        entry.setActorAccountId(cause.actorAccountId());
        auditRepository.save(entry);
    }
}
