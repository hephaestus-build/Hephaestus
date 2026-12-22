package de.tum.cit.aet.hephaestus.connections.connection;

import de.tum.cit.aet.hephaestus.connections.ConnectionChangeLog;
import de.tum.cit.aet.hephaestus.connections.connection.audit.ConnectionAudit;
import de.tum.cit.aet.hephaestus.connections.connection.audit.ConnectionAuditRepository;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/** Audit writes and the lifecycle lock that stay in the consuming use case's transaction. */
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

    @Override
    @Transactional(propagation = Propagation.MANDATORY)
    public void recordAdministrativeChange(
            long workspaceId,
            long connectionId,
            String eventType,
            long actorAccountId,
            String correlationId,
            String detail) {
        Connection connection = connectionRepository
                .findByIdAndWorkspaceId(connectionId, workspaceId)
                .orElseThrow();
        var audit = new ConnectionAudit(
                connection,
                eventType,
                connection.getState(),
                connection.getState(),
                "ADMIN",
                null,
                correlationId,
                detail);
        audit.setActorAccountId(actorAccountId);
        auditRepository.save(audit);
    }

    /** Records a provider outcome that no administrator caused, in the transaction that decided it. */
    @Transactional(propagation = Propagation.MANDATORY)
    public void recordSystemEvent(Connection connection, String eventType, String detail) {
        auditRepository.save(new ConnectionAudit(
                connection,
                eventType,
                connection.getState(),
                connection.getState(),
                "SYSTEM",
                null,
                UUID.randomUUID().toString(),
                detail));
    }
}
