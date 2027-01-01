package de.tum.cit.aet.hephaestus.context.connections.connection;

import de.tum.cit.aet.hephaestus.context.connections.integrations.Integration.Operation;
import de.tum.cit.aet.hephaestus.context.connections.integrations.Requests.Principal;
import java.util.Locale;
import java.util.Set;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

@Service
@RequiredArgsConstructor
class AllowedOperations implements ConnectionActions {
    private final ConnectionRepository connections;

    @Override
    @Transactional(readOnly = true)
    public Set<Operation> enabled(Principal principal) {
        return connections
                .findByIdAndWorkspaceId(principal.connection(), principal.workspace())
                .filter(row -> row.getState() == ConnectionState.ACTIVE
                        && row.getKind().path().equals(principal.integration()))
                .map(Connection::getAllowedActions)
                .orElse(Set.of());
    }

    @Override
    @Transactional(propagation = Propagation.MANDATORY)
    public boolean permits(Principal principal, Operation operation, boolean undo) {
        return connections
                .shareAction(
                        principal.workspace(),
                        principal.connection(),
                        principal.integration().toUpperCase(Locale.ROOT),
                        operation.name())
                // An active connection and the person's own grant authorize a direct message.
                .map(enabled ->
                        operation == Operation.DIRECT_MESSAGE || ConnectionActions.allowed(enabled, operation, undo))
                .orElse(false);
    }
}
