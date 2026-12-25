package de.tum.cit.aet.hephaestus.work.scm.workspace;

import de.tum.cit.aet.hephaestus.work.scm.domain.team.Team;
import org.jspecify.annotations.Nullable;

/**
 * The tenancy key for a workspace's synced teams: the organization that the workspace is bound to.
 *
 * <p>{@code team} carries no {@code workspace_id}, so team reads and authorization scope on the ID of the
 * organization, which a sync sets by the provider's ID. A team without an organization is in no scope.
 *
 * @see WorkspaceTeamScopeResolver
 */
public record WorkspaceTeamScope(long organizationId) {
    public boolean contains(@Nullable Team team) {
        return team != null && team.belongsTo(organizationId);
    }
}
