package de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.lifecycle;

import de.tum.cit.aet.hephaestus.context.entities.items.spi.ToolRootErasure;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.WorkspaceSyncStates;
import de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.organization.Organization;
import de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.organization.OrganizationMembershipRepository;
import de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.organization.OrganizationRepository;
import de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.team.Team;
import de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.team.TeamRepository;
import de.tum.cit.aet.hephaestus.organizations.workspaces.spi.WorkspaceRoots;
import java.util.ArrayList;
import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/**
 * Deletes the teams and the members of an organization that no workspace has any more. The organization row stays.
 */
@Component
@RequiredArgsConstructor
class GitHubRootErasure implements ToolRootErasure {
    private final OrganizationRepository organizations;
    private final OrganizationMembershipRepository members;
    private final TeamRepository teams;
    private final WorkspaceRoots.Organizations links;
    private final WorkspaceSyncStates states;

    @Override
    @Transactional(propagation = Propagation.MANDATORY)
    public Step begin(
            long workspaceId,
            @Nullable Long connectionId,
            Collection<Long> releasedRoots,
            Collection<Long> repositoryIds) {
        // Only the repositories and the pull requests name the workspace of a team without an organization.
        var unclaimed = new LinkedHashMap<Organization, List<Long>>();
        if (!releasedRoots.isEmpty()) {
            for (Organization organization : organizations.findAllByIdForUpdate(releasedRoots)) {
                if (organizations.stillLinked(organization.getId())) {
                    if (connectionId != null && !links.linkedTo(workspaceId).contains(organization.getId())) {
                        teams.deleteOrganizationSettings(workspaceId, organization.getId());
                    }
                    continue;
                }
                unclaimed.put(organization, unclaimedTeams(organization, List.of(organization.getId()), repositoryIds));
            }
        }
        return remaining -> finish(workspaceId, connectionId, unclaimed, remaining);
    }

    private int finish(
            long workspaceId,
            @Nullable Long connectionId,
            Map<Organization, List<Long>> unclaimed,
            List<Long> remainingRepositoryIds) {
        // A team without an organization can still serve another connection of the workspace.
        if (connectionId != null) {
            unclaimed.replaceAll((organization, ids) -> {
                if (ids.isEmpty()) return ids;
                var kept =
                        Set.copyOf(unclaimedTeams(organization, links.linkedTo(workspaceId), remainingRepositoryIds));
                return ids.stream().filter(id -> !kept.contains(id)).toList();
            });
        }

        // The teams are locked before their settings, as in the job that deletes them after their retention.
        var ids = unclaimed.values().stream()
                .flatMap(List::stream)
                .distinct()
                .sorted()
                .toList();
        List<Team> locked = ids.isEmpty() ? List.of() : teams.findAllByIdInAndOrganizationIsNull(ids);
        if (connectionId == null) {
            teams.deleteSettings(workspaceId);
        } else if (!ids.isEmpty()) {
            teams.deleteSettingsOfTeamsWithoutOrganization(workspaceId, ids.toArray(Long[]::new));
        }

        int deleted = 0;
        for (var entry : unclaimed.entrySet()) {
            deleted += delete(
                    entry.getKey(),
                    locked.stream()
                            .filter(team -> entry.getValue().contains(team.getId()))
                            .toList());
        }
        return deleted;
    }

    private int delete(Organization organization, List<Team> unclaimed) {
        var gone = new ArrayList<Team>(
                teams.findAllByOrganizationIdAndServerId(organization.getId(), organization.getServerId()));
        // Another workspace whose team sync can still claim the team keeps its settings for it.
        unclaimed.stream()
                .filter(team -> !UnclaimedTeamRetentionJob.awaitsATeamSync(team, teams, states))
                .forEach(gone::add);
        teams.deleteAll(gone);
        members.deleteByOrganizationId(organization.getId());
        return gone.size();
    }

    private List<Long> unclaimedTeams(
            Organization organization, Collection<Long> organizationIds, Collection<Long> repositoryIds) {
        return teams.findIdsWithoutOrganizationLinkedTo(
                organization.getServerId(), organizationIds.toArray(Long[]::new), repositoryIds.toArray(Long[]::new));
    }
}
