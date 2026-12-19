package de.tum.cit.aet.hephaestus.workspaces.project;

import de.tum.cit.aet.hephaestus.core.exception.EntityNotFoundException;
import de.tum.cit.aet.hephaestus.core.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.workspaces.integration.core.spi.ContentAudienceGuard;
import de.tum.cit.aet.hephaestus.workspaces.project.dto.TeamProjectRefDTO;
import de.tum.cit.aet.hephaestus.workspaces.project.dto.TeamProjectViewDTO;
import de.tum.cit.aet.hephaestus.workspaces.project.dto.TeamProjectViewMemberDTO;
import de.tum.cit.aet.hephaestus.workspaces.spi.WorkspaceQueries;
import java.util.Comparator;
import java.util.List;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;

/**
 * A team project as its readers see it, and the reader's own team projects. The content audience guard decides, as on
 * the team's reviews. Every other reader, an unknown or removed team and a team of another workspace get the same
 * answer. A read writes nothing.
 */
@Service
@ConditionalOnServerRole
@RequiredArgsConstructor
// One snapshot for the guard and the payload: a reader removed while the request runs never sees a later member.
@Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
public class TeamProjectReadService {

    private final ProjectTeamRepository teams;
    private final ProjectTeamMemberRepository members;
    private final TeamProjectRoster roster;
    private final ContentAudienceGuard audience;
    private final WorkspaceQueries workspaces;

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
     * the other teams are on the admin screen. While team mentoring is off, the list is not there at all, which the
     * guard's empty answer could not say.
     */
    public List<TeamProjectRefDTO> mine(long workspaceId, long accountId) {
        if (!teamMentoring(workspaceId)) {
            throw new EntityNotFoundException("Team projects are not available in this workspace.");
        }
        var readable = audience.readableTeams(workspaceId, accountId);
        return members.findStandingTeamIdsOfMember(workspaceId, accountId).stream()
                .filter(readable::contains)
                .flatMap(teamId -> teams.findStandingName(workspaceId, teamId).stream()
                        .map(name -> new TeamProjectRefDTO(teamId, name)))
                .sorted(Comparator.comparing(TeamProjectRefDTO::name, String.CASE_INSENSITIVE_ORDER)
                        .thenComparing(TeamProjectRefDTO::id))
                .toList();
    }

    /** Team projects exist only while team mentoring is on, as in {@link TeamProjectService}. */
    private boolean teamMentoring(long workspaceId) {
        return workspaces
                .findById(workspaceId)
                .map(workspace -> workspace.features().teamMentorEnabled())
                .orElse(false);
    }

    private static EntityNotFoundException teamNotFound(UUID teamId) {
        return new EntityNotFoundException("team project", teamId.toString());
    }
}
