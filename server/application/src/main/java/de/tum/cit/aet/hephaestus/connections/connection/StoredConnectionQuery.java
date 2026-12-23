package de.tum.cit.aet.hephaestus.connections.connection;

import de.tum.cit.aet.hephaestus.accounts.identity.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.connections.provider.ConnectionConfig;
import java.util.Optional;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** What the adapter of a tool reads of its own connections. The stored settings stay inside Connections. */
@Service
@RequiredArgsConstructor
@Transactional(readOnly = true)
public class StoredConnectionQuery {
    private final ConnectionRepository connections;

    /** The connection that is active now. */
    public Optional<StoredConnection> findActive(long workspaceId, IntegrationKind kind) {
        return connections
                .findActive(workspaceId, kind)
                .map(connection ->
                        new StoredConnection(connection.getId(), connection.getConfig(), connection.hasCredentials()));
    }

    /** All values come from one row. The credential itself is not among them. */
    public record StoredConnection(long id, ConnectionConfig config, boolean hasCredentials) {}
}
