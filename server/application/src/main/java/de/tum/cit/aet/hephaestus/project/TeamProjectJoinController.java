package de.tum.cit.aet.hephaestus.project;

import de.tum.cit.aet.hephaestus.core.auth.web.CurrentAccount;
import de.tum.cit.aet.hephaestus.core.exception.ProblemType;
import de.tum.cit.aet.hephaestus.core.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.project.dto.TeamProjectJoinDTO;
import de.tum.cit.aet.hephaestus.project.dto.TeamProjectJoinPreviewDTO;
import de.tum.cit.aet.hephaestus.project.dto.TeamProjectJoinRequestDTO;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.media.Content;
import io.swagger.v3.oas.annotations.media.Schema;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.dao.ConcurrencyFailureException;
import org.springframework.http.HttpStatus;
import org.springframework.http.ProblemDetail;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * A signed-in person sees where a team project's join link leads and joins through it.
 *
 * <p>The routes are outside the workspace filter, because the filter admits only current members and a join link also
 * admits a person who is not one yet. The workspace comes from the link's token: the service finds the token only in
 * the team workspace that the path's slug names, under that workspace's row lock, and answers every other case with the
 * same 404. So the slug selects nothing that the token does not already prove. An instance admin's elevation plays no
 * part here: an instance admin joins as any person does. Leaving stays workspace-scoped
 * ({@link TeamProjectLeaveController}).
 */
@RestController
@ConditionalOnServerRole
@RequestMapping("/team-project-joins/{workspaceSlug}")
@PreAuthorize("isAuthenticated()")
@RequiredArgsConstructor
public class TeamProjectJoinController {

    private final TeamProjectService teamProjects;

    @PostMapping("/preview")
    @Operation(
            operationId = "previewTeamProjectJoin",
            summary = "See the team project that a join link leads to",
            description = "Answers the team's name, its workspace and what joining it means for the caller. It joins"
                    + " nothing and changes nothing.")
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
            description = "The link leads to no team project that the caller can join",
            content = @Content(schema = @Schema(implementation = ProblemDetail.class)))
    public TeamProjectJoinPreviewDTO previewJoin(
            @PathVariable String workspaceSlug, @Valid @RequestBody TeamProjectJoinRequestDTO request) {
        return teamProjects.previewJoin(workspaceSlug, CurrentAccount.requireId(), request.token());
    }

    @PostMapping
    @Operation(
            operationId = "joinTeamProject",
            summary = "Join a team project through its join link",
            description = "The caller becomes a member of the team now, and a member of its workspace when they are"
                    + " not one yet. Joining again changes nothing and answers the same team membership.")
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
            description = "The link leads to no team project that the caller can join",
            content = @Content(schema = @Schema(implementation = ProblemDetail.class)))
    @ApiResponse(
            responseCode = "409",
            description = "Another change got in the way (problem type concurrent-modification)",
            content = @Content(schema = @Schema(implementation = ProblemDetail.class)))
    public TeamProjectJoinDTO join(
            @PathVariable String workspaceSlug, @Valid @RequestBody TeamProjectJoinRequestDTO request) {
        return teamProjects.join(workspaceSlug, CurrentAccount.requireId(), request.token());
    }

    /** A lock that another change holds past the bound, or a deadlock: the request changed nothing. */
    @ExceptionHandler(ConcurrencyFailureException.class)
    ProblemDetail handleBusy() {
        return ProblemType.CONCURRENT_MODIFICATION.problem(
                HttpStatus.CONFLICT, "Concurrent modification", "Another change got in the way. Try again.");
    }
}
