package de.tum.cit.aet.hephaestus.practices.review;

import de.tum.cit.aet.hephaestus.core.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.core.security.SecurityUtils;
import de.tum.cit.aet.hephaestus.practices.review.dto.ReviewFileCoverageDTO;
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
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;

/**
 * Which files a team project's review covered, for the team's current members and the workspace's staff (ADR 0167
 * decision 3; REVIEWS-CONTRACT § Coverage by file). It decides through the content audience guard, as the other member
 * routes do. Instance-admin elevation gives no access.
 */
@ConditionalOnServerRole
@WorkspaceScopedController
@TeamOnly
@Tag(name = "Team reviews")
@PreAuthorize("@workspaceSecure.isMemberWithoutElevation()")
@RequiredArgsConstructor
public class TeamReviewCoverageController {
    private final ReviewFileCoverageService coverage;

    @GetMapping("/team-projects/{teamProjectId}/reviews/{reviewId}/coverage")
    @Operation(
            operationId = "getTeamReviewFileCoverage",
            summary = "Get which files a review of your team project covered",
            description = "Each practice with its counts, and each file with what became of each of its practices,"
                    + " sorted by path. A current member of the team and the workspace's staff read it. Any other"
                    + " reader, a review of another team project and an unknown review get the same 404.")
    @ApiResponse(responseCode = "200", description = "The review's coverage by file")
    @ApiResponse(
            responseCode = "404",
            description = "No review of this team project that the reader may read",
            content =
                    @Content(
                            mediaType = MediaType.APPLICATION_PROBLEM_JSON_VALUE,
                            schema = @Schema(implementation = ProblemDetail.class)))
    public ReviewFileCoverageDTO getTeamReviewFileCoverage(
            WorkspaceContext workspace, @PathVariable UUID teamProjectId, @PathVariable UUID reviewId) {
        return coverage.teamCoverage(
                workspace.id(),
                teamProjectId,
                reviewId,
                SecurityUtils.getCurrentAccountId().orElseThrow());
    }
}
