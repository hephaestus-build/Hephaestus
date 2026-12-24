package de.tum.cit.aet.hephaestus.workspaces.project;

import de.tum.cit.aet.hephaestus.accounts.auth.web.CurrentAccount;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.workspaces.context.TeamOnly;
import de.tum.cit.aet.hephaestus.workspaces.context.WorkspaceContext;
import de.tum.cit.aet.hephaestus.workspaces.context.WorkspaceScopedController;
import de.tum.cit.aet.hephaestus.workspaces.project.dto.TeamProjectRefDTO;
import de.tum.cit.aet.hephaestus.workspaces.project.dto.TeamProjectViewDTO;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.media.Content;
import io.swagger.v3.oas.annotations.media.Schema;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import java.util.List;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.http.MediaType;
import org.springframework.http.ProblemDetail;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;

/**
 * A team project as its readers see it, and the reader's own team projects. Only a current member of the team reads
 * it (ADR 0167). Instance-admin elevation gives no access. For one team project the content audience guard decides, as on
 * the team's reviews, so it answers 404 while team mentoring is off in the workspace. The reader's own list stays then,
 * so that they can leave a team.
 */
@ConditionalOnServerRole
@WorkspaceScopedController
@TeamOnly
@RequestMapping("/team-projects")
@PreAuthorize("@workspaceSecure.isMemberWithoutElevation()")
@RequiredArgsConstructor
public class TeamProjectReadController {

    private final TeamProjectReadService teamProjects;

    @GetMapping("/mine")
    @Operation(
            operationId = "listMyTeamProjects",
            summary = "List your team projects",
            description = "The team projects that you are a current member of, by name. A workspace admin also gets"
                    + " only their own. While the team mentor is off, you can leave a team but not open it.")
    @ApiResponse(responseCode = "200", description = "Your team projects")
    public List<TeamProjectRefDTO> listMyTeamProjects(WorkspaceContext workspace) {
        return teamProjects.mine(workspace.id(), CurrentAccount.requireId());
    }

    @GetMapping("/{teamId}")
    @Operation(
            operationId = "getTeamProject",
            summary = "Get a team project",
            description = "Its name and the names of its current members. Reading it changes nothing.")
    @ApiResponse(responseCode = "200", description = "The team project")
    @ApiResponse(
            responseCode = "404",
            description = "No team project that the reader may read, or team mentoring is off in the workspace",
            content =
                    @Content(
                            mediaType = MediaType.APPLICATION_PROBLEM_JSON_VALUE,
                            schema = @Schema(implementation = ProblemDetail.class)))
    public TeamProjectViewDTO getTeamProject(WorkspaceContext workspace, @PathVariable UUID teamId) {
        return teamProjects.view(workspace.id(), teamId, CurrentAccount.requireId());
    }
}
