package de.tum.cit.aet.hephaestus.context.connections.connection;

import de.tum.cit.aet.hephaestus.context.connections.integrations.Integration.Operation;
import de.tum.cit.aet.hephaestus.context.connections.integrations.Requests.Principal;
import java.util.Set;
import org.springframework.modulith.NamedInterface;

@NamedInterface(name = "connection", propagate = false)
public interface ConnectionActions {
    Set<Operation> enabled(Principal principal);

    boolean permits(Principal principal, Operation operation, boolean undo);

    static boolean allowed(boolean enabled, Operation operation, boolean undo) {
        return enabled
                || (undo
                        && switch (operation) {
                            case REACT, COMMENT, REPLY, DIRECT_MESSAGE, ANNOUNCE -> true;
                            default -> false;
                        });
    }
}
