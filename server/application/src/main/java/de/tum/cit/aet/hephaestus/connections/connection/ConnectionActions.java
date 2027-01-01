package de.tum.cit.aet.hephaestus.connections.connection;

import de.tum.cit.aet.hephaestus.connections.contract.Integration.Operation;
import de.tum.cit.aet.hephaestus.connections.contract.Requests.Principal;
import java.util.Set;
import lombok.RequiredArgsConstructor;
import org.springframework.modulith.NamedInterface;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

@Service
@RequiredArgsConstructor
@NamedInterface(name = "connection", propagate = false)
public class ConnectionActions {
    private final ConnectionRepository connections;
    private final ConnectionLocks locks;

    @Transactional(propagation = Propagation.MANDATORY)
    public boolean permits(Principal principal, Operation operation, boolean undo) {
        if (!locks.shareActive(principal.workspace(), principal.connection())) return false;
        return connections
                .findByIdAndWorkspaceId(principal.connection(), principal.workspace())
                .filter(connection -> connection.getKind().path().equals(principal.integration()))
                .map(connection -> allowed(connection.getAllowedActions(), operation, undo))
                .orElse(false);
    }

    static boolean allowed(Set<Operation> enabled, Operation operation, boolean undo) {
        return enabled.contains(operation)
                || (undo
                        && switch (operation) {
                            case REACT, COMMENT, REPLY, DIRECT_MESSAGE, ANNOUNCE -> true;
                            default -> false;
                        });
    }
}
