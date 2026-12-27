package de.tum.cit.aet.hephaestus.reviews.review;

import de.tum.cit.aet.hephaestus.accounts.access.SecurityUtils;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.reviews.review.dto.ReviewDetailDTO;
import de.tum.cit.aet.hephaestus.reviews.review.dto.ReviewFileCoverageDTO;
import de.tum.cit.aet.hephaestus.workspaces.authorization.RequireAtLeastWorkspaceAdmin;
import de.tum.cit.aet.hephaestus.workspaces.context.TeamOnly;
import de.tum.cit.aet.hephaestus.workspaces.context.WorkspaceContext;
import de.tum.cit.aet.hephaestus.workspaces.context.WorkspaceScopedController;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.media.Content;
import io.swagger.v3.oas.annotations.media.Schema;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import io.swagger.v3.oas.annotations.tags.Tag;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.http.MediaType;
import org.springframework.http.ProblemDetail;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;

/** One review as an administrator reads it. {@link ReviewSummaryController} lists the reviews. */
@ConditionalOnServerRole
@WorkspaceScopedController
@TeamOnly
@RequestMapping("/practices/reviews")
@Tag(name = "Practice reviews")
@RequiredArgsConstructor
@RequireAtLeastWorkspaceAdmin
public class ReviewDetailController {
    private final ReviewDetailQueryService details;
    private final ReviewFileCoverageService coverage;

    @GetMapping("/{reviewId}")
    @Operation(operationId = "getReview", summary = "Get a review")
    public ReviewDetailDTO get(WorkspaceContext ws, @PathVariable UUID reviewId) {
        return details.detailForRequester(
                ws.id(), reviewId, SecurityUtils.getCurrentAccountId().orElseThrow());
    }

    @GetMapping("/{reviewId}/coverage")
    @Operation(
            operationId = "getReviewFileCoverage",
            summary = "Get which files a review covered",
            description = "Each practice with its counts, and each file with what became of each of its practices,"
                    + " sorted by path. Only the workspace's owner and admins read this route; any other reader gets"
                    + " 403. Coverage for a team review requires current team membership while team mentoring is on."
                    + " Other administrators get a 404 for the coverage. Team members can use"
                    + " getTeamReviewFileCoverage.")
    @ApiResponse(responseCode = "200", description = "The review's coverage by file")
    @ApiResponse(
            responseCode = "404",
            description = "No review that the reader may read. A team review reads only while team mentoring is on",
            content =
                    @Content(
                            mediaType = MediaType.APPLICATION_PROBLEM_JSON_VALUE,
                            schema = @Schema(implementation = ProblemDetail.class)))
    public ReviewFileCoverageDTO getReviewFileCoverage(WorkspaceContext ws, @PathVariable UUID reviewId) {
        return coverage.coverage(
                ws.id(), reviewId, SecurityUtils.getCurrentAccountId().orElseThrow());
    }
}
