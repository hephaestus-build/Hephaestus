package de.tum.cit.aet.hephaestus.integration.submission;

import de.tum.cit.aet.hephaestus.core.RecentSignInExempt;
import de.tum.cit.aet.hephaestus.core.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.core.security.SecurityUtils;
import de.tum.cit.aet.hephaestus.workspace.context.TeamOnly;
import de.tum.cit.aet.hephaestus.workspace.context.WorkspaceContext;
import de.tum.cit.aet.hephaestus.workspace.context.WorkspaceScopedController;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.media.Content;
import io.swagger.v3.oas.annotations.media.Schema;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import io.swagger.v3.oas.annotations.tags.Tag;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.http.MediaType;
import org.springframework.http.ProblemDetail;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.PathVariable;

/** What a member does with a team project's submitted work. Instance-admin elevation gives no access. */
@ConditionalOnServerRole
@WorkspaceScopedController
@TeamOnly
@Tag(name = "Team work", description = "The work that a team project submitted, as its current members act on it")
@PreAuthorize("@workspaceSecure.isMemberWithoutElevation()")
@RequiredArgsConstructor
public class TeamVersionController {

    private final TeamVersionWithdrawals withdrawals;

    @DeleteMapping("/team-projects/{teamProjectId}/versions/{versionId}")
    @RecentSignInExempt(
            reason = "withdraws one version of team work; a member can submit the work again, and it is reviewed anew")
    @Operation(
            operationId = "withdrawTeamVersion",
            summary = "Withdraw a version of your team's work",
            description = "Deletes the content of the version at once. A cleanup that runs every hour deletes its"
                    + " review results and the feedback that rests on them. The team's decisions stay. This cannot be"
                    + " undone: submit the work again. A version that has already ended stays as it is.")
    @ApiResponse(responseCode = "204", description = "The version is withdrawn or had already ended")
    @ApiResponse(
            responseCode = "404",
            description = "You cannot withdraw this version: its workspace is not active, the team mentor is off, your"
                    + " account is not active, you are not a current member of the team project, or the team project"
                    + " has no such version",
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
