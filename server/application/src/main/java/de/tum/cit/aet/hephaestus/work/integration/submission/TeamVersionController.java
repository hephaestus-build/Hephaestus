package de.tum.cit.aet.hephaestus.work.integration.submission;

import de.tum.cit.aet.hephaestus.core.RecentSignInExempt;
import de.tum.cit.aet.hephaestus.core.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.core.security.SecurityUtils;
import de.tum.cit.aet.hephaestus.core.web.CursorPageDTO;
import de.tum.cit.aet.hephaestus.work.integration.submission.dto.TeamVersionContentDTO;
import de.tum.cit.aet.hephaestus.work.integration.submission.dto.TeamVersionDTO;
import de.tum.cit.aet.hephaestus.workspaces.context.TeamOnly;
import de.tum.cit.aet.hephaestus.workspaces.context.WorkspaceContext;
import de.tum.cit.aet.hephaestus.workspaces.context.WorkspaceScopedController;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.media.Content;
import io.swagger.v3.oas.annotations.media.Schema;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.http.MediaType;
import org.springframework.http.ProblemDetail;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.validation.annotation.Validated;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestParam;

/** What a member does with a team project's submitted work. Instance-admin elevation gives no access. */
@ConditionalOnServerRole
@WorkspaceScopedController
@TeamOnly
@Tag(name = "Team work", description = "The work that a team project submitted, as its current members act on it")
@PreAuthorize("@workspaceSecure.isMemberWithoutElevation()")
@RequiredArgsConstructor
@Validated
public class TeamVersionController {

    private final TeamVersionWithdrawals withdrawals;
    private final TeamVersionHistory history;

    @GetMapping("/team-projects/{teamProjectId}/versions")
    @Operation(
            operationId = "listTeamVersions",
            summary = "List the versions of your team's work",
            description = "Every version that the team submitted, newest first. A version that has ended stays in the"
                    + " list without its title.")
    @ApiResponse(responseCode = "200", description = "A page of the team's versions")
    @ApiResponse(
            responseCode = "404",
            description = "You cannot read the team project's versions: its workspace is not active, the team mentor is"
                    + " off, your account is not active, you are not a current member of the team project, or it does"
                    + " not exist",
            content =
                    @Content(
                            mediaType = MediaType.APPLICATION_PROBLEM_JSON_VALUE,
                            schema = @Schema(implementation = ProblemDetail.class)))
    public CursorPageDTO<TeamVersionDTO> listTeamVersions(
            WorkspaceContext workspace,
            @PathVariable UUID teamProjectId,
            @RequestParam(required = false) @Nullable String cursor,
            @RequestParam(defaultValue = "25") @Min(1) @Max(100) int size) {
        return history.list(
                workspace.id(),
                teamProjectId,
                SecurityUtils.getCurrentAccountId().orElseThrow(),
                cursor,
                size);
    }

    @GetMapping("/team-projects/{teamProjectId}/versions/{versionId}")
    @Operation(
            operationId = "getTeamVersion",
            summary = "Read a version of your team's work as it was captured",
            description = "The submitted document and its elements. A version that is no longer available has neither,"
                    + " and no title.")
    @ApiResponse(responseCode = "200", description = "The version")
    @ApiResponse(
            responseCode = "404",
            description = "You cannot read this version: its workspace is not active, the team mentor is off, your"
                    + " account is not active, you are not a current member of the team project, or the team project"
                    + " has no such version",
            content =
                    @Content(
                            mediaType = MediaType.APPLICATION_PROBLEM_JSON_VALUE,
                            schema = @Schema(implementation = ProblemDetail.class)))
    public TeamVersionContentDTO getTeamVersion(
            WorkspaceContext workspace, @PathVariable UUID teamProjectId, @PathVariable UUID versionId) {
        return history.read(
                workspace.id(),
                teamProjectId,
                versionId,
                SecurityUtils.getCurrentAccountId().orElseThrow());
    }

    @DeleteMapping("/team-projects/{teamProjectId}/versions/{versionId}")
    @RecentSignInExempt(
            reason = "withdraws one version of team work; a member can submit the work again, and it is reviewed anew")
    @Operation(
            operationId = "withdrawTeamVersion",
            summary = "Withdraw a version of your team's work",
            description = "Deletes the content of the version at once. A cleanup that runs every hour deletes its"
                    + " review results and the feedback that rests on them. The team's decisions stay. This cannot be"
                    + " undone: submit the work again. A version that has already ended stays as it is. It works"
                    + " while the team mentor is off too.")
    @ApiResponse(responseCode = "204", description = "The version is withdrawn or had already ended")
    @ApiResponse(
            responseCode = "404",
            description = "You cannot withdraw this version: its workspace is not active, your account is not active,"
                    + " you are not a current member of the team project, or the team project has no such version",
            content =
                    @Content(
                            mediaType = MediaType.APPLICATION_PROBLEM_JSON_VALUE,
                            schema = @Schema(implementation = ProblemDetail.class)))
    @ApiResponse(
            responseCode = "409",
            description = "Another change is in progress. Try again",
            content =
                    @Content(
                            mediaType = MediaType.APPLICATION_PROBLEM_JSON_VALUE,
                            schema = @Schema(implementation = ProblemDetail.class)))
    public ResponseEntity<Void> withdrawTeamVersion(
            WorkspaceContext workspace, @PathVariable UUID teamProjectId, @PathVariable UUID versionId) {
        withdrawals.withdraw(
                workspace.id(),
                teamProjectId,
                versionId,
                SecurityUtils.getCurrentAccountId().orElseThrow());
        return ResponseEntity.noContent().build();
    }
}
