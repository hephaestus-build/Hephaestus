package de.tum.cit.aet.hephaestus.connections.integration.core.connection;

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
public class ConnectionLoginErasure {
    private final ConnectionRepository connections;

    /** Whether every one of these ids is a GitHub or GitLab connection of the workspace. */
    @Transactional(propagation = Propagation.MANDATORY)
    public boolean allScm(long workspaceId, Collection<Long> connectionIds) {
        return connections.countScmConnections(workspaceId, connectionIds.toArray(Long[]::new)) == connectionIds.size();
    }

    /** Whether the workspace has, or had, a GitLab group connection: its namespace is a group's, not a person's. */
    @Transactional(propagation = Propagation.MANDATORY)
    public boolean belongsToGitLabGroup(long workspaceId) {
        return connections.hasGitLabGroupConnection(workspaceId);
    }

    /** The display names of these connections of the workspace. */
    @Transactional(propagation = Propagation.MANDATORY)
    public List<String> names(long workspaceId, Collection<Long> connectionIds) {
        return connections.findDisplayNamesForErasure(workspaceId, connectionIds.toArray(Long[]::new));
    }

    /**
     * Names these connections of the workspace {@code label} and removes the login from their settings, moving their
     * version. Returns how many changed; a connection already erased is not counted again.
     */
    @Transactional(propagation = Propagation.MANDATORY)
    public int erase(long workspaceId, Collection<Long> connectionIds, String label) {
        return connections.eraseLogin(workspaceId, connectionIds.toArray(Long[]::new), label);
    }
}
