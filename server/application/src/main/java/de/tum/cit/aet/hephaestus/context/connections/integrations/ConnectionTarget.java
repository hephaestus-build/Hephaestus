package de.tum.cit.aet.hephaestus.context.connections.integrations;

import de.tum.cit.aet.hephaestus.accounts.identities.spi.IntegrationKind;
import java.util.UUID;
import org.jspecify.annotations.Nullable;

/**
 * What a connect or a change of a connection aims at. It is not a connection: a first connect has none until the
 * provider confirms it.
 *
 * @param connectionId the connection that the caller reconnects or changes, or null when the caller named none
 */
public record ConnectionTarget(
        IntegrationKind kind,
        long workspaceId,
        @Nullable Long connectionId,
        @Nullable UUID appId) {
    public ConnectionTarget(IntegrationKind kind, long workspaceId, @Nullable Long connectionId) {
        this(kind, workspaceId, connectionId, null);
    }

    public static ConnectionTarget of(WorkspaceConnectionRef connection) {
        return new ConnectionTarget(connection.kind(), connection.workspaceId(), connection.connectionId());
    }
}
