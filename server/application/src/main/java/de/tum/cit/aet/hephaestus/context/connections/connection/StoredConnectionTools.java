package de.tum.cit.aet.hephaestus.context.connections.connection;

import de.tum.cit.aet.hephaestus.context.connections.integrations.Requests.Principal;
import java.util.Optional;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

@Service
@RequiredArgsConstructor
class StoredConnectionTools implements ConnectionTools {
    private final ConnectionRepository connections;

    @Override
    @Transactional(readOnly = true)
    public Optional<String> find(long workspaceId, long connectionId) {
        return active(workspaceId, connectionId);
    }

    private Optional<String> active(long workspaceId, long connectionId) {
        return connections
                .findByIdAndWorkspaceId(connectionId, workspaceId)
                .filter(row -> row.getState() == ConnectionState.ACTIVE)
                .map(row -> row.getKind().path());
    }

    @Override
    @Transactional(propagation = Propagation.MANDATORY)
    public boolean hold(Principal principal) {
        return connections
                        .shareActive(principal.workspace(), principal.connection())
                        .isPresent()
                && active(principal.workspace(), principal.connection())
                        .filter(principal.integration()::equals)
                        .isPresent();
    }
}
