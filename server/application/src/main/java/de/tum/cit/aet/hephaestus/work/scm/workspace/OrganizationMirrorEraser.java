package de.tum.cit.aet.hephaestus.work.scm.workspace;

import de.tum.cit.aet.hephaestus.work.scm.domain.organization.Organization;
import de.tum.cit.aet.hephaestus.work.scm.domain.organization.OrganizationMembershipRepository;
import de.tum.cit.aet.hephaestus.work.scm.domain.team.Team;
import de.tum.cit.aet.hephaestus.work.scm.domain.team.TeamRepository;
import de.tum.cit.aet.hephaestus.work.spi.WorkspaceSyncStates;
import java.util.ArrayList;
import java.util.List;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

/** Deletes the teams and the memberships of an organization that no workspace has any more. */
@Component
@RequiredArgsConstructor
class OrganizationMirrorEraser {

    private final TeamRepository teamRepository;
    private final OrganizationMembershipRepository organizationMembershipRepository;
    private final WorkspaceSyncStates states;

    /**
     * Runs in the transaction of the caller, which holds the row of the workspace that had the organization last.
     *
     * @param unassignedTeams the locked teams without an organization that belonged to the workspace
     * @return the number of deleted teams
     */
    int erase(Organization organization, List<Team> unassignedTeams) {
        List<Team> teams = new ArrayList<>(teamRepository.findAllByOrganizationIdAndProviderId(
                organization.getId(), organization.getProviderId()));
        // Another workspace whose team sync can still claim the team keeps its settings for it.
        unassignedTeams.stream()
                .filter(team -> !UnclaimedTeamRetentionJob.awaitsATeamSync(team, teamRepository, states))
                .forEach(teams::add);
        teamRepository.deleteAll(teams);
        organizationMembershipRepository.deleteByOrganizationId(organization.getId());
        return teams.size();
    }
}
