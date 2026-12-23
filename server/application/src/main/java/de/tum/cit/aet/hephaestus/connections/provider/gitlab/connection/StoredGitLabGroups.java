package de.tum.cit.aet.hephaestus.connections.provider.gitlab.connection;

import de.tum.cit.aet.hephaestus.accounts.identity.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.connections.connection.GroupConnections;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

@Component
@RequiredArgsConstructor
class StoredGitLabGroups implements GroupConnections {
    private final GitLabConnectionRepository connections;

    @Override
    public IntegrationKind kind() {
        return IntegrationKind.GITLAB;
    }

    @Override
    @Transactional(propagation = Propagation.MANDATORY)
    public boolean belongsToGroup(long workspaceId) {
        return connections.hasGroupConnection(workspaceId);
    }
}
