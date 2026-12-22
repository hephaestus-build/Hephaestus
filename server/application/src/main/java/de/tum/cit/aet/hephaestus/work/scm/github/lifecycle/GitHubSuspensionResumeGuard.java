package de.tum.cit.aet.hephaestus.work.scm.github.lifecycle;

import de.tum.cit.aet.hephaestus.accounts.identity.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.connections.spi.ConnectionQueries;
import de.tum.cit.aet.hephaestus.workspaces.spi.WorkspaceResumeBlockedException;
import de.tum.cit.aet.hephaestus.workspaces.spi.WorkspaceResumeGuard;
import org.springframework.stereotype.Component;

/** GitHub resumes the workspace of an installation it unsuspends, so an admin's resume waits for that. */
@Component
class GitHubSuspensionResumeGuard implements WorkspaceResumeGuard {

    private final ConnectionQueries.ActiveSources connections;

    GitHubSuspensionResumeGuard(ConnectionQueries.ActiveSources connections) {
        this.connections = connections;
    }

    @Override
    public void verifyResumable(long workspaceId) {
        if (connections.isProviderSuspended(workspaceId, IntegrationKind.GITHUB)) {
            throw new WorkspaceResumeBlockedException(
                    "GitHub has suspended the Hephaestus app for this workspace. Unsuspend the app in the GitHub"
                            + " settings of the organization or account. Then resume the workspace if an admin also suspended it.");
        }
    }
}
