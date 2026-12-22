package de.tum.cit.aet.hephaestus.connections.connection;

import java.time.Instant;
import java.util.Optional;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
@Transactional(readOnly = true)
public class ConnectionMetadataQuery {
    private final ConnectionAuditRepository connectionAuditRepository;

    public ConnectionMetadataQuery(ConnectionAuditRepository connectionAuditRepository) {
        this.connectionAuditRepository = connectionAuditRepository;
    }

    /** When the connection last became active, by its transition rows; empty when none records it. */
    public Optional<Instant> latestActivation(long workspaceId, long connectionId) {
        return connectionAuditRepository.latestActivation(workspaceId, connectionId);
    }

    /** When a new authorization last made the connection active. An admin who resumes a connection stores no credential. */
    public Optional<Instant> latestAuthorization(long workspaceId, long connectionId) {
        return connectionAuditRepository.latestAuthorization(workspaceId, connectionId);
    }
}
