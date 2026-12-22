package de.tum.cit.aet.hephaestus.connections.scm.gitlab;

import de.tum.cit.aet.hephaestus.connections.connection.ConnectionConfig.GitLabConfig;
import java.util.Optional;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

@Component
@RequiredArgsConstructor
class StoredGitLabGroups implements GitLabGroups {
    private final GitLabConnectionRepository connections;

    @Override
    @Transactional(readOnly = true)
    public Optional<Long> findDisconnected(long workspaceId, String serverUrl) {
        return connections.findDisconnectedConfigs(workspaceId, serverUrl).stream()
                .filter(GitLabConfig.class::isInstance)
                .map(config -> ((GitLabConfig) config).gitlabGroupId())
                .findFirst();
    }

    @Override
    @Transactional(propagation = Propagation.MANDATORY)
    public boolean belongsToGroup(long workspaceId) {
        return connections.hasGroupConnection(workspaceId);
    }
}
