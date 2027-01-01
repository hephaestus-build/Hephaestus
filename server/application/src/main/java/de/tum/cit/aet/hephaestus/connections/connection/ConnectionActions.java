package de.tum.cit.aet.hephaestus.connections.connection;

import de.tum.cit.aet.hephaestus.connections.contract.Integration.Operation;
import de.tum.cit.aet.hephaestus.connections.contract.Requests.Principal;
import java.util.Locale;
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

    @Transactional(propagation = Propagation.MANDATORY)
    public boolean permits(Principal principal, Operation operation, boolean undo) {
        return connections
                .shareAction(
                        principal.workspace(),
                        principal.connection(),
                        principal.integration().toUpperCase(Locale.ROOT),
                        operation.name())
                .map(enabled -> allowed(enabled, operation, undo))
                .orElse(false);
    }

    static boolean allowed(boolean enabled, Operation operation, boolean undo) {
        return enabled
                || (undo
                        && switch (operation) {
                            case REACT, COMMENT, REPLY, DIRECT_MESSAGE, ANNOUNCE -> true;
                            default -> false;
                        });
    }
}
