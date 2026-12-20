package de.tum.cit.aet.hephaestus.workspaces.project;

import de.tum.cit.aet.hephaestus.accounts.auth.web.CurrentAccount;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.workspaces.context.TeamOnly;
import de.tum.cit.aet.hephaestus.workspaces.context.WorkspaceContext;
import de.tum.cit.aet.hephaestus.workspaces.context.WorkspaceScopedController;
import de.tum.cit.aet.hephaestus.workspaces.project.dto.RecordTeamDecisionRequestDTO;
import de.tum.cit.aet.hephaestus.workspaces.project.dto.TeamDecisionDTO;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.media.Content;
import io.swagger.v3.oas.annotations.media.Schema;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import java.util.List;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ProblemDetail;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;

/**
 * What a team project decided about the problems of its work, for its current members (ADR 0165 decision 8, ADR 0167
 * decision 3). Everyone else, an unknown team and a team of another workspace get the same 404. Instance-admin
 * elevation gives no access.
 */
@ConditionalOnServerRole
@WorkspaceScopedController
@TeamOnly
@RequestMapping("/team-projects/{teamProjectId}/decisions")
@Tag(name = "Team decisions", description = "What a team project decided about the problems of its work")
@PreAuthorize("@workspaceSecure.isMemberWithoutElevation()")
@RequiredArgsConstructor
public class TeamDecisionController {

    private final TeamDecisionService decisions;

    @GetMapping
    @Operation(
            operationId = "listTeamDecisions",
            summary = "List your team's decisions",
            description = "The current decision about each problem, newest first. With a problem id, only the decision"
                    + " about that problem. A decision whose problem you cannot read now has no problem. Reading"
                    + " records nothing.")
    @ApiResponse(responseCode = "200", description = "The team's current decisions")
    @ApiResponse(
            responseCode = "404",
            description =
                    "No team project, or no problem, that you may read, or team mentoring is off in the workspace",
            content =
                    @Content(
                            mediaType = MediaType.APPLICATION_PROBLEM_JSON_VALUE,
                            schema = @Schema(implementation = ProblemDetail.class)))
    public List<TeamDecisionDTO> listTeamDecisions(
            WorkspaceContext workspace,
            @PathVariable UUID teamProjectId,
            @RequestParam(required = false) @Nullable UUID problemId) {
        return decisions.list(workspace.id(), teamProjectId, problemId, CurrentAccount.requireId());
    }

    @PostMapping
    @Operation(
            operationId = "recordTeamDecision",
            summary = "Record your team's decision about a problem",
            description = "Records a decision in your own words. A later decision about the same problem names the"
                    + " current one, which it replaces. The earlier decision stays in the team's record.")
    @ApiResponse(responseCode = "201", description = "The decision, as the team reads it now")
    @ApiResponse(
            responseCode = "400",
            description = "The state or the note is not valid",
            content =
                    @Content(
                            mediaType = MediaType.APPLICATION_PROBLEM_JSON_VALUE,
                            schema = @Schema(implementation = ProblemDetail.class)))
    @ApiResponse(
            responseCode = "404",
            description = "No team project, problem or decision that you may act on: the team mentor is off, your"
                    + " account is not active, you are not a current member, or the problem or decision is not your"
                    + " team's",
            content =
                    @Content(
                            mediaType = MediaType.APPLICATION_PROBLEM_JSON_VALUE,
                            schema = @Schema(implementation = ProblemDetail.class)))
    @ApiResponse(
            responseCode = "409",
            description = "The decision about this problem changed since you saw it (problem type"
                    + " changed-since-shown), or another change is in progress. Read the decisions again",
            content =
                    @Content(
                            mediaType = MediaType.APPLICATION_PROBLEM_JSON_VALUE,
                            schema = @Schema(implementation = ProblemDetail.class)))
    public ResponseEntity<TeamDecisionDTO> recordTeamDecision(
            WorkspaceContext workspace,
            @PathVariable UUID teamProjectId,
            @Valid @RequestBody RecordTeamDecisionRequestDTO request) {
        return ResponseEntity.status(HttpStatus.CREATED)
                .body(decisions.record(workspace.id(), teamProjectId, request, CurrentAccount.requireId()));
    }
}
