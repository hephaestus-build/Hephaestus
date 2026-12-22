package de.tum.cit.aet.hephaestus.connections.connection;

import de.tum.cit.aet.hephaestus.connections.api.ConnectionLoginErasure;
import java.util.Collection;
import java.util.List;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/**
 * The connection side of a person erasure of a personal workspace's provider namespace (#6172): a connection's
 * selected connections' names, and their erasure. Each read and write names the workspace too.
 */
@Component
@RequiredArgsConstructor
class WorkspaceConnectionLoginErasure implements ConnectionLoginErasure {
    private final ConnectionRepository connections;

    @Override
    @Transactional(propagation = Propagation.MANDATORY)
    public boolean allScm(long workspaceId, Collection<Long> connectionIds) {
        return connections.countScmConnections(workspaceId, connectionIds.toArray(Long[]::new)) == connectionIds.size();
    }

    @Override
    @Transactional(propagation = Propagation.MANDATORY)
    public boolean belongsToGitLabGroup(long workspaceId) {
        return connections.hasGitLabGroupConnection(workspaceId);
    }

    @Override
    @Transactional(propagation = Propagation.MANDATORY)
    public List<String> names(long workspaceId, Collection<Long> connectionIds) {
        return connections.findDisplayNamesForErasure(workspaceId, connectionIds.toArray(Long[]::new));
    }

    @Override
    @Transactional(propagation = Propagation.MANDATORY)
    public int erase(long workspaceId, Collection<Long> connectionIds, String label) {
        return connections.eraseLogin(workspaceId, connectionIds.toArray(Long[]::new), label);
    }
}
