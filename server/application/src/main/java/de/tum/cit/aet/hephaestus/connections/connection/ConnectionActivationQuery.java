package de.tum.cit.aet.hephaestus.connections.connection;

import java.time.Instant;
import java.util.Optional;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
@Transactional(readOnly = true)
@RequiredArgsConstructor
public class ConnectionActivationQuery {
    private final ConnectionRepository connections;

    /** When the connection last became active; empty when no activation is recorded. */
    public Optional<Instant> latestActivation(long workspaceId, long connectionId) {
        return connections.findActivatedAt(connectionId, workspaceId);
    }

    /** When the connection was made. A reconnect keeps this time. */
    public Optional<Instant> createdAt(long workspaceId, long connectionId) {
        return connections.findCreatedAt(connectionId, workspaceId);
    }
}
