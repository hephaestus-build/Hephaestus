package de.tum.cit.aet.hephaestus.project;

import de.tum.cit.aet.hephaestus.integration.core.spi.TeamSubmissionRefusedException;
import de.tum.cit.aet.hephaestus.project.dto.HostTeamDTO;
import de.tum.cit.aet.hephaestus.workspace.context.TeamOnly;
import de.tum.cit.aet.hephaestus.workspace.context.WorkspaceContext;
import de.tum.cit.aet.hephaestus.workspace.context.WorkspaceScopedController;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.media.Content;
import io.swagger.v3.oas.annotations.media.Schema;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import io.swagger.v3.oas.annotations.security.SecurityRequirement;
import io.swagger.v3.oas.annotations.tags.Tag;
import java.util.Objects;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.http.ProblemDetail;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;

/**
 * What an editor host's session may read of one team: {@code /workspaces/{workspaceSlug}/host/teams/{teamId}/...}.
 * The host chain has checked rule 5 for the session, the team and the slug of its workspace before a handler runs.
 */
@WorkspaceScopedController
@TeamOnly
@RequestMapping("/host/teams")
@Tag(name = "Host")
@SecurityRequirement(name = "hostSession")
@RequiredArgsConstructor
public class WorkspaceHostTeamController {

    private final ProjectTeamRepository teams;

    @GetMapping("/{teamId}")
    @Operation(
            operationId = "getHostTeam",
            summary = "Read one team project of this session",
            description = "Answers like an unknown team when the session's account is not a current member of the team"
                    + " and of its workspace, the team is removed, or the path names another slug than the current one"
                    + " of the team's workspace.")
    @ApiResponse(
            responseCode = "404",
            description = "No such team for this account (unknown-team)",
            content = @Content(schema = @Schema(implementation = ProblemDetail.class)))
    public HostTeamDTO read(
            @AuthenticationPrincipal HostSessionPrincipal session,
            WorkspaceContext workspace,
            @PathVariable UUID teamId) {
        var scope = Objects.requireNonNull(session.team(), "the host chain resolves the team of this path");
        // A team that went away since the chain checked it answers like an unknown team.
        String name = teams.findStandingName(workspace.id(), scope.teamId())
                .orElseThrow(
                        () -> new TeamSubmissionRefusedException(TeamSubmissionRefusedException.Reason.UNAVAILABLE));
        return new HostTeamDTO(scope.teamId(), name, workspace.slug(), workspace.displayName());
    }
}
