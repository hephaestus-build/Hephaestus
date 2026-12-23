package de.tum.cit.aet.hephaestus.work.scm.workspace;

import de.tum.cit.aet.hephaestus.work.scm.domain.team.Team;
import org.jspecify.annotations.Nullable;

/**
 * The tenancy key for a workspace's synced teams: {@code (organizationLogin, providerId)}.
 *
 * <p>{@code team} carries no {@code workspace_id}, so team reads and authorization scope on this
 * pair of the organization that the workspace is linked to. The path that the workspace itself stores is
 * no key: it stays when another organization takes that path. Teams are stored with the same pair, and the {@code (provider_id,
 * organization)} prefix of {@code uk_team_provider_organization_slug}. Matching on the org login
 * alone leaks between tenants whose organizations share a login on different providers. Holding
 * both halves as one value makes dropping one of them unrepresentable.
 *
 * @see WorkspaceTeamScopeResolver
 */
public record WorkspaceTeamScope(String organizationLogin, Long providerId) {
    public boolean contains(@Nullable Team team) {
        return (team != null
                && team.getOrganization() != null
                && team.getOrganization().equalsIgnoreCase(organizationLogin)
                && team.getProviderId() != null
                && providerId.equals(team.getProviderId()));
    }
}
