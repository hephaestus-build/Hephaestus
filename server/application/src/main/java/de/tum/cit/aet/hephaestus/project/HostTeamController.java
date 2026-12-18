package de.tum.cit.aet.hephaestus.project;

import de.tum.cit.aet.hephaestus.core.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.integration.core.spi.TeamSubmissions;
import de.tum.cit.aet.hephaestus.integration.core.spi.TeamSubmissions.Sender;
import de.tum.cit.aet.hephaestus.project.dto.HostTeamDTO;
import de.tum.cit.aet.hephaestus.workspace.spi.WorkspaceMemberships;
import de.tum.cit.aet.hephaestus.workspace.spi.WorkspaceSummaryQuery;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.security.SecurityRequirement;
import io.swagger.v3.oas.annotations.tags.Tag;
import java.util.List;
import java.util.Objects;
import java.util.stream.Collectors;
import lombok.RequiredArgsConstructor;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * The teams that an editor host's session may act for. One session covers every team of its account across workspaces,
 * so the host asks which they are, and names the chosen team and its workspace in the path of every later call
 * ({@link WorkspaceHostTeamController}).
 */
@RestController
@ConditionalOnServerRole
@RequestMapping("/host/teams")
@Tag(name = "Host")
@SecurityRequirement(name = "hostSession")
@RequiredArgsConstructor
public class HostTeamController {

    private final ProjectTeamMemberRepository members;
    private final WorkspaceMemberships workspaceMembers;
    private final WorkspaceSummaryQuery workspaces;
    private final TeamSubmissions submissions;

    @GetMapping
    @Operation(
            operationId = "listHostTeams",
            summary = "List the team projects this session may act for",
            description = "The teams of the session's account that are not removed, in active workspaces with the team"
                    + " mentor on where the account is still a member, in name order: each team that the"
                    + " team's own read answers.")
    public List<HostTeamDTO> list(@AuthenticationPrincipal HostSessionPrincipal session) {
        var standing = members.findStandingTeamsOfAccount(session.accountId()).stream()
                .filter(team -> workspaceMembers
                                .activeRole(team.workspaceId(), session.accountId())
                                .isPresent()
                        && workspaces
                                .findState(team.workspaceId())
                                .filter(WorkspaceSummaryQuery.WorkspaceState::active)
                                .isPresent()
                        && submissions.admits(new Sender(team.workspaceId(), team.teamId(), session.accountId())))
                .toList();
        var names = workspaces.findAllByIds(standing.stream()
                .map(ProjectTeamMemberRepository.AccountTeam::workspaceId)
                .collect(Collectors.toSet()));
        return standing.stream()
                .filter(team -> names.containsKey(team.workspaceId()))
                .map(team -> {
                    var workspace = Objects.requireNonNull(names.get(team.workspaceId()));
                    return new HostTeamDTO(team.teamId(), team.teamName(), workspace.slug(), workspace.displayName());
                })
                .toList();
    }
}
