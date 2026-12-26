package de.tum.cit.aet.hephaestus.work.scm.github.lifecycle;

import de.tum.cit.aet.hephaestus.accounts.identity.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.connections.connection.ActiveConnections;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionProblemType;
import de.tum.cit.aet.hephaestus.workspaces.spi.WorkspaceResumeBlockedException;
import de.tum.cit.aet.hephaestus.workspaces.spi.WorkspaceResumeGuard;
import org.springframework.stereotype.Component;

/** GitHub resumes the workspace of an installation it unsuspends, so an admin's resume waits for that. */
@Component
class GitHubSuspensionResumeGuard implements WorkspaceResumeGuard {

    private final ActiveConnections connections;

    GitHubSuspensionResumeGuard(ActiveConnections connections) {
        this.connections = connections;
    }

    @Override
    public void verifyResumable(long workspaceId) {
        if (connections
                .findActive(workspaceId, IntegrationKind.GITHUB)
                .filter(source -> source.has(ConnectionProblemType.PROVIDER_SUSPENDED))
                .isPresent()) {
            throw new WorkspaceResumeBlockedException(
                    "GitHub has suspended the Hephaestus app for this workspace. Unsuspend the app in the GitHub"
                            + " settings of the organization or account. Then resume the workspace if an admin also suspended it.");
        }
    }
}
