package de.tum.cit.aet.hephaestus.organizations.workspaces.host;

import de.tum.cit.aet.hephaestus.accounts.sessions.clientsession.InstalledClientKind;
import de.tum.cit.aet.hephaestus.accounts.sessions.web.AccountPrincipal;
import java.util.UUID;
import org.jspecify.annotations.Nullable;

/**
 * The editor-host session that a host request carries (ADR 0175), after rule 5 held for it at this request: the
 * session is live, its account is active and, on a route that names a workspace, the account is a current
 * member of it. A host route reads it as its principal and takes its scope from it alone.
 *
 * @param workspaceId the workspace that the path names; null on a route that names none
 */
public record HostSessionPrincipal(
        UUID sessionId,
        long accountId,
        InstalledClientKind clientKind,
        @Nullable Long workspaceId) implements AccountPrincipal {

    @Override
    public @Nullable Long verifiedWorkspaceId() {
        return workspaceId;
    }
}
