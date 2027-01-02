package de.tum.cit.aet.hephaestus.context.connections.connection;

import de.tum.cit.aet.hephaestus.accounts.identities.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.context.connections.integrations.ConnectionCheck;
import de.tum.cit.aet.hephaestus.context.connections.integrations.ConnectionCheck.Answer;
import de.tum.cit.aet.hephaestus.context.connections.integrations.ConnectionCheckDTO;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.platform.web.errors.EntityNotFoundException;
import java.util.List;
import java.util.Map;
import java.util.function.Function;
import java.util.stream.Collectors;
import org.springframework.stereotype.Component;

/** Asks the provider of a connection whether its access still works. It stores nothing. */
@Component
@ConditionalOnServerRole
class ConnectionChecks {
    private final ConnectionRepository connections;
    private final Map<IntegrationKind, ConnectionCheck> checks;

    ConnectionChecks(ConnectionRepository connections, List<ConnectionCheck> checks) {
        this.connections = connections;
        this.checks = checks.stream().collect(Collectors.toUnmodifiableMap(ConnectionCheck::kind, Function.identity()));
    }

    ConnectionCheckDTO check(long workspaceId, long connectionId) {
        IntegrationKind kind = connections
                .findByIdAndWorkspaceId(connectionId, workspaceId)
                .filter(connection -> connection.getState() == ConnectionState.ACTIVE)
                .map(Connection::getKind)
                .orElseThrow(() -> new EntityNotFoundException("Connection", Long.toString(connectionId)));
        ConnectionCheck check = checks.get(kind);
        if (check == null) {
            throw new ConnectionModeConflictException(
                    "This server has this integration turned off, so Hephaestus cannot check this connection.");
        }
        return switch (check.check(workspaceId, connectionId)) {
            case Answer.Known known -> known.state();
            case Answer.Unknown unknown ->
                throw TokenChecks.unanswered(unknown.why(), "does not know whether this connection works");
        };
    }
}
