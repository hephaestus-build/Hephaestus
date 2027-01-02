package de.tum.cit.aet.hephaestus.context.integrations.github.connections.installation;

import de.tum.cit.aet.hephaestus.accounts.identities.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.context.connections.connection.ConnectAttempt;
import de.tum.cit.aet.hephaestus.context.connections.connection.ConnectionCompletion;
import de.tum.cit.aet.hephaestus.context.connections.integrations.ConnectRefusedException;
import de.tum.cit.aet.hephaestus.context.integrations.github.connections.credential.GitHubAppTokenService;
import de.tum.cit.aet.hephaestus.organizations.workspaces.contract.Workspaces;
import de.tum.cit.aet.hephaestus.organizations.workspaces.spi.WorkspaceSummaryQuery;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.platform.tenancy.OrganizationJobs;
import de.tum.cit.aet.hephaestus.platform.web.errors.AccessForbiddenException;
import de.tum.cit.aet.hephaestus.platform.web.errors.EntityNotFoundException;
import de.tum.cit.aet.hephaestus.platform.web.errors.ProblemType;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.web.server.ResponseStatusException;

/** Connects an installation to a workspace that its installer already administers. */
@Service
@ConditionalOnServerRole
@RequiredArgsConstructor
class GitHubInstallationConnect {
    private final WorkspaceSummaryQuery summaries;
    private final Workspaces workspaces;
    private final ConnectionCompletion completion;
    private final GitHubAppTokenService app;

    /**
     * One answer for a workspace that does not exist and one that the caller does not administer. Its problem type tells
     * the client that the code from GitHub is still unused, so no refusal after the use of the code may have it.
     */
    ConnectAttempt begin(String workspaceSlug, long callerAccountId) {
        return summaries
                .findActiveIdBySlug(workspaceSlug)
                .filter(id ->
                        workspaces.find(id).filter(facts -> !facts.personal()).isPresent())
                .map(id -> begin(id, callerAccountId))
                .orElseThrow(() -> notAdmin(null));
    }

    private ConnectAttempt begin(long workspaceId, long callerAccountId) {
        try {
            return OrganizationJobs.workspace(workspaceId)
                    .call(() -> completion.begin(workspaceId, IntegrationKind.GITHUB, callerAccountId));
        } catch (AccessForbiddenException | EntityNotFoundException refused) {
            throw notAdmin(refused);
        }
    }

    private static ResponseStatusException notAdmin(@Nullable Exception cause) {
        var refused = new ResponseStatusException(
                HttpStatus.FORBIDDEN, "You can connect GitHub only to a workspace that you administer.", cause);
        refused.getBody().setType(ProblemType.INSTALLATION_WORKSPACE_REFUSED.uri());
        return refused;
    }

    /** The completion holds the workspace and asks for the role again. */
    void connect(ConnectAttempt attempt, GitHubInstallationReader.Installation live) {
        try {
            OrganizationJobs.workspace(attempt.workspaceId())
                    .run(() -> completion.completeFirstConnection(
                            attempt, new VerifiedInstallation(live.data()).completed(app.appId())));
        } catch (ConnectRefusedException | ConnectionCompletion.InstanceConnectedElsewhereException refused) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, refused.getMessage(), refused);
        } catch (IllegalStateException changed) {
            throw new ResponseStatusException(
                    HttpStatus.CONFLICT, "The workspace changed while you connected GitHub. Try again.", changed);
        }
    }
}
