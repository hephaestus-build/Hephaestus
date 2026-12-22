package de.tum.cit.aet.hephaestus.connections.scm.gitlab;

import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

@Component
@RequiredArgsConstructor
class StoredGitLabGroups implements GitLabGroups {
    private final GitLabConnectionRepository connections;

    @Override
    @Transactional(propagation = Propagation.MANDATORY)
    public boolean belongsToGroup(long workspaceId) {
        return connections.hasGroupConnection(workspaceId);
    }
}
