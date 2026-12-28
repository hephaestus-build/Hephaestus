package de.tum.cit.aet.hephaestus.workspaces.spi;

import de.tum.cit.aet.hephaestus.workspaces.context.WorkspaceContext;
import java.util.List;
import java.util.Optional;

/** The workspaces that an account can read source work in, from its own memberships and nothing else. */
public interface MemberWorkspaces {

    List<WorkspaceContext> activeTeamWorkspaces(long accountId);

    Optional<WorkspaceContext> activeTeamWorkspace(long accountId, long workspaceId);

    /**
     * The active team workspaces in which the account is an active member and which have an active GitHub or GitLab
     * connection, by display name. A suspended workspace, a personal space, a left membership and a workspace of
     * another account are never in the list. Each context carries the account's own role, never an elevated one.
     */
    List<WorkspaceContext> activeScmWorkspaces(long accountId);
}
