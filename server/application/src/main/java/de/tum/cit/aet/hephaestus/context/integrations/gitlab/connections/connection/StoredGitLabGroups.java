package de.tum.cit.aet.hephaestus.context.integrations.gitlab.connections.connection;

import de.tum.cit.aet.hephaestus.accounts.identities.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.context.connections.connection.GroupConnections;
import de.tum.cit.aet.hephaestus.context.connections.connection.StoredConnectionQuery;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

@Component
@RequiredArgsConstructor
class StoredGitLabGroups implements GroupConnections {
    private final StoredConnectionQuery connections;

    @Override
    public IntegrationKind kind() {
        return IntegrationKind.GITLAB;
    }

    @Override
    @Transactional(propagation = Propagation.MANDATORY)
    public boolean belongsToGroup(long workspaceId) {
        // Also a connection that ended names the group of the workspace.
        return connections.findAll(workspaceId, IntegrationKind.GITLAB).stream()
                .anyMatch(connection -> connection.config().providerAccountId() != null);
    }
}
