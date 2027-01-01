package de.tum.cit.aet.hephaestus.context.connections.connection;

import de.tum.cit.aet.hephaestus.accounts.identities.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.context.connections.integrations.ConnectionTokenStateDTO;
import de.tum.cit.aet.hephaestus.context.connections.integrations.StoredTokenCheck;
import de.tum.cit.aet.hephaestus.context.connections.integrations.StoredTokenCheck.Answer;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.platform.web.errors.EntityNotFoundException;
import java.util.List;
import java.util.Map;
import java.util.function.Function;
import java.util.stream.Collectors;
import org.springframework.stereotype.Component;

/** Reads the state of the stored token of a connection from its provider. */
@Component
@ConditionalOnServerRole
class StoredTokens {
    private final ConnectionRepository connections;
    private final Map<IntegrationKind, StoredTokenCheck> checks;

    StoredTokens(ConnectionRepository connections, List<StoredTokenCheck> checks) {
        this.connections = connections;
        this.checks =
                checks.stream().collect(Collectors.toUnmodifiableMap(StoredTokenCheck::kind, Function.identity()));
    }

    ConnectionTokenStateDTO state(long workspaceId, long connectionId) {
        IntegrationKind kind = connections
                .findByIdAndWorkspaceId(connectionId, workspaceId)
                .map(Connection::getKind)
                .orElseThrow(() -> new EntityNotFoundException("Connection", Long.toString(connectionId)));
        StoredTokenCheck check = checks.get(kind);
        if (check == null) {
            throw new ConnectionModeConflictException(
                    "Hephaestus cannot read the state of the token of this connection.");
        }
        return switch (check.check(workspaceId, connectionId)) {
            case Answer.Known known -> known.state();
            case Answer.Unknown unknown -> throw TokenChecks.unanswered(unknown.why(), "cannot show its state");
        };
    }
}
