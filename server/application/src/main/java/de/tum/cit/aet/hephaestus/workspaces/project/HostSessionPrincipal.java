package de.tum.cit.aet.hephaestus.workspaces.project;

import de.tum.cit.aet.hephaestus.accounts.auth.clientsession.InstalledClientKind;
import de.tum.cit.aet.hephaestus.accounts.auth.web.AccountPrincipal;
import java.util.UUID;
import org.jspecify.annotations.Nullable;

/**
 * The editor-host session that a host request carries (ADR 0175), after rule 5 held for it at this request: the
 * session is live, its account is active and, on a route that names a workspace or a team, the account is a current
 * member of each. A host route reads it as its principal and takes its scope from it alone.
 *
 * @param workspaceId the workspace that the path names; null on a route that names none
 * @param team the team the path names; null on a route that names none
 */
public record HostSessionPrincipal(
        UUID sessionId,
        long accountId,
        InstalledClientKind clientKind,
        @Nullable Long workspaceId,
        @Nullable HostTeamScope team)
        implements AccountPrincipal {

    @Override
    public @Nullable Long verifiedWorkspaceId() {
        return workspaceId;
    }

    /** The one team project of the request, with the workspace that owns it. */
    public record HostTeamScope(long workspaceId, UUID teamId) {}
}
