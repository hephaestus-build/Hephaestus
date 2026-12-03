package de.tum.cit.aet.hephaestus.project;

import de.tum.cit.aet.hephaestus.core.RecentSignInExempt;
import de.tum.cit.aet.hephaestus.core.auth.web.CurrentAccount;
import de.tum.cit.aet.hephaestus.core.exception.ProblemType;
import de.tum.cit.aet.hephaestus.core.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.project.dto.TeamProjectJoinDTO;
import de.tum.cit.aet.hephaestus.project.dto.TeamProjectJoinPreviewDTO;
import de.tum.cit.aet.hephaestus.project.dto.TeamProjectJoinRequestDTO;
import de.tum.cit.aet.hephaestus.workspace.context.TeamOnly;
import de.tum.cit.aet.hephaestus.workspace.context.WorkspaceContext;
import de.tum.cit.aet.hephaestus.workspace.context.WorkspaceScopedController;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.media.Content;
import io.swagger.v3.oas.annotations.media.Schema;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import jakarta.validation.Valid;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.dao.ConcurrencyFailureException;
import org.springframework.http.HttpStatus;
import org.springframework.http.ProblemDetail;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;

/**
 * A person's own team project acts: see where a join link leads, join through it, and leave a team. A signed-in person
 * who is not a member of the workspace reaches the preview and the join, and no other route (WorkspaceContextFilter);
 * the join makes them a member. Every refusal of a link is the answer to a workspace that does not exist. Every route
 * answers 404 while team mentoring is off in the workspace.
 */
@WorkspaceScopedController
@TeamOnly
@RequestMapping("/team-projects")
@RequiredArgsConstructor
@ConditionalOnServerRole
public class TeamProjectJoinController {

    private final TeamProjectJoinService joins;
    private final TeamProjectService teamProjects;

    @PostMapping("/join-preview")
    @Operation(
            operationId = "previewTeamProjectJoin",
            summary = "See the team project that a join link leads to",
            description =
                    "Answers the team's name and what joining it means for the caller: a caller who is not a member of"
                            + " the workspace hears that joining makes them one. It joins nothing and changes nothing.")
    @ApiResponse(
            responseCode = "200",
            description = "Where the link leads",
            content = @Content(schema = @Schema(implementation = TeamProjectJoinPreviewDTO.class)))
    @ApiResponse(
            responseCode = "400",
            description = "The body holds no well-formed token",
            content = @Content(schema = @Schema(implementation = ProblemDetail.class)))
    @ApiResponse(
            responseCode = "404",
            description = "The link leads to no team project that the caller can join: the answer to a workspace that"
                    + " does not exist",
            content = @Content(schema = @Schema(implementation = ProblemDetail.class)))
    public TeamProjectJoinPreviewDTO previewJoin(
            WorkspaceContext workspace, @Valid @RequestBody TeamProjectJoinRequestDTO request) {
        return joins.previewJoin(workspace.id(), CurrentAccount.requireId(), request.token());
    }

    @PostMapping("/joins")
    @Operation(
            operationId = "joinTeamProject",
            summary = "Join a team project through its join link",
            description = "The caller becomes a member of the team now. A caller who is not a member of the workspace"
                    + " becomes one with the MEMBER role in the same act; a member keeps their role. Leaving the team"
                    + " keeps the workspace membership. Joining again changes nothing and answers the same team"
                    + " membership.")
    @ApiResponse(
            responseCode = "200",
            description = "The caller is a member of the team project",
            content = @Content(schema = @Schema(implementation = TeamProjectJoinDTO.class)))
    @ApiResponse(
            responseCode = "400",
            description = "The body holds no well-formed token",
            content = @Content(schema = @Schema(implementation = ProblemDetail.class)))
    @ApiResponse(
            responseCode = "404",
            description = "The link leads to no team project that the caller can join: the answer to a workspace that"
                    + " does not exist",
            content = @Content(schema = @Schema(implementation = ProblemDetail.class)))
    @ApiResponse(
            responseCode = "409",
            description = "Another change got in the way (problem type concurrent-modification)",
            content = @Content(schema = @Schema(implementation = ProblemDetail.class)))
    public TeamProjectJoinDTO join(WorkspaceContext workspace, @Valid @RequestBody TeamProjectJoinRequestDTO request) {
        return joins.join(workspace.id(), CurrentAccount.requireId(), request.token());
    }

    @DeleteMapping("/{teamId}/members/me")
    @Operation(
            operationId = "leaveTeamProject",
            summary = "Leave a team project",
            description =
                    "The caller loses access to the team at once and stays a member of the workspace. Joining again"
                            + " is a new act and restores nothing.")
    @ApiResponse(responseCode = "204", description = "The caller is not a member of the team project")
    @ApiResponse(
            responseCode = "404",
            description = "The workspace has no such team project, or team mentoring is off",
            content = @Content(schema = @Schema(implementation = ProblemDetail.class)))
    @ApiResponse(
            responseCode = "409",
            description = "Another change got in the way (problem type concurrent-modification)",
            content = @Content(schema = @Schema(implementation = ProblemDetail.class)))
    @ApiResponse(
            responseCode = "503",
            description = "The caller left and the recovery record is pending (journal-pending)",
            content = @Content(schema = @Schema(implementation = ProblemDetail.class)))
    @RecentSignInExempt(reason = "the caller leaves a team by their own act; a join link or an admin brings them back")
    public ResponseEntity<Void> leave(WorkspaceContext workspace, @PathVariable UUID teamId) {
        teamProjects.leave(workspace.id(), teamId, CurrentAccount.requireId());
        return ResponseEntity.noContent().build();
    }

    /** A lock that another change holds past the bound, or a deadlock: the request changed nothing. */
    @ExceptionHandler(ConcurrencyFailureException.class)
    ProblemDetail handleBusy() {
        return ProblemType.CONCURRENT_MODIFICATION.problem(
                HttpStatus.CONFLICT, "Concurrent modification", "Another change got in the way. Try again.");
    }
}
