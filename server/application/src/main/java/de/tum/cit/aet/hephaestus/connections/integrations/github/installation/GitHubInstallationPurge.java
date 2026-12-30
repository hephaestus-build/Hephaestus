package de.tum.cit.aet.hephaestus.connections.integrations.github.installation;

import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.workspaces.contract.WorkspacePurgeContributor;
import org.springframework.stereotype.Component;

/** An adopted installation whose workspace is purged stays adopted, with no workspace. */
@Component
@ConditionalOnServerRole
class GitHubInstallationPurge implements WorkspacePurgeContributor {
    private final GitHubInstallationRepository requests;

    GitHubInstallationPurge(GitHubInstallationRepository requests) {
        this.requests = requests;
    }

    @Override
    public void deleteWorkspaceData(Long workspaceId) {
        requests.clearWorkspace(workspaceId);
    }
}
