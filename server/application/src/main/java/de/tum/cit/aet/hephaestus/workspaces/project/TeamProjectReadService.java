package de.tum.cit.aet.hephaestus.workspaces.project;

import de.tum.cit.aet.hephaestus.platform.errors.EntityNotFoundException;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.workspaces.project.dto.TeamProjectRefDTO;
import de.tum.cit.aet.hephaestus.workspaces.project.dto.TeamProjectViewDTO;
import de.tum.cit.aet.hephaestus.workspaces.project.dto.TeamProjectViewMemberDTO;
import de.tum.cit.aet.hephaestus.workspaces.spi.ContentAudienceGuard;
import de.tum.cit.aet.hephaestus.workspaces.spi.ProjectTeamMembership;
import java.util.Comparator;
import java.util.List;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;

/**
 * A team project as its readers see it, and the reader's own team projects. The content audience guard decides about a
 * team, as on its reviews. Every other reader, an unknown or removed team and a team of another workspace get the same
 * answer. The own list needs only current memberships, so a member can leave while the team mentor is off. A read writes
 * nothing.
 */
@Service
@ConditionalOnServerRole
@RequiredArgsConstructor
// One snapshot for the guard and the payload: a reader removed while the request runs never sees a later member.
@Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
public class TeamProjectReadService {

    private final ProjectTeamRepository teams;
    private final TeamProjectRoster roster;
    private final ContentAudienceGuard audience;
    private final ProjectTeamMembership memberships;

    /** The team's name and its current members' names. */
    public TeamProjectViewDTO view(long workspaceId, UUID teamId, long accountId) {
        if (!audience.mayReadTeam(workspaceId, teamId, accountId)) throw teamNotFound(teamId);
        String name = teams.findStandingName(workspaceId, teamId).orElseThrow(() -> teamNotFound(teamId));
        var members = roster.membersOf(workspaceId, teamId);
        return new TeamProjectViewDTO(
                teamId,
                name,
                members.stream()
                        .map(member -> new TeamProjectViewMemberDTO(member.displayName()))
                        .toList());
    }

    /**
     * The team projects that the reader is a current member of, by name. A workspace admin also sees only their own:
     * the other teams are on the admin screen. The list stays while team mentoring is off, when the reader can open none
     * of the teams, so that they can still leave one.
     */
    public List<TeamProjectRefDTO> mine(long workspaceId, long accountId) {
        return memberships.currentTeams(workspaceId, accountId).stream()
                .flatMap(teamId -> teams.findStandingName(workspaceId, teamId).stream()
                        .map(name -> new TeamProjectRefDTO(teamId, name)))
                .sorted(Comparator.comparing(TeamProjectRefDTO::name, String.CASE_INSENSITIVE_ORDER)
                        .thenComparing(TeamProjectRefDTO::id))
                .toList();
    }

    private static EntityNotFoundException teamNotFound(UUID teamId) {
        return new EntityNotFoundException("team project", teamId.toString());
    }
}
