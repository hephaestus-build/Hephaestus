package de.tum.cit.aet.hephaestus.reviews.review;

import de.tum.cit.aet.hephaestus.accounts.access.RateLimit;
import de.tum.cit.aet.hephaestus.accounts.access.RateLimited;
import de.tum.cit.aet.hephaestus.accounts.access.SecurityUtils;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.platform.web.CursorPageDTO;
import de.tum.cit.aet.hephaestus.reviews.review.dto.ReviewDetailDTO;
import de.tum.cit.aet.hephaestus.reviews.review.dto.ReviewSummaryDTO;
import de.tum.cit.aet.hephaestus.reviews.review.dto.TeamReviewRequestDTO;
import de.tum.cit.aet.hephaestus.reviews.review.dto.TeamReviewRequestedDTO;
import de.tum.cit.aet.hephaestus.reviews.spi.TeamReviewRequests;
import de.tum.cit.aet.hephaestus.workspaces.context.TeamOnly;
import de.tum.cit.aet.hephaestus.workspaces.context.WorkspaceContext;
import de.tum.cit.aet.hephaestus.workspaces.context.WorkspaceScopedController;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.media.Content;
import io.swagger.v3.oas.annotations.media.Schema;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.http.MediaType;
import org.springframework.http.ProblemDetail;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.validation.annotation.Validated;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestParam;

/**
 * A team project's reviews, for its current members (ADR 0167 decision 3). Each route checks the content audience
 * guard. A review outside the reader's audience or workspace answers with the same 404 as an unknown review. Only a
 * current member asks for a review. Instance-admin elevation gives no access.
 */
@ConditionalOnServerRole
@WorkspaceScopedController
@TeamOnly
@Tag(name = "Team reviews", description = "A team project's reviews, as its current members read them")
@PreAuthorize("@workspaceSecure.isMemberWithoutElevation()")
@RequiredArgsConstructor
@Validated
public class TeamReviewController {
    private final TeamReviewQueryService reviews;
    private final TeamReviewRequests requests;

    @GetMapping("/team-projects/{teamProjectId}/reviews")
    @Operation(
            operationId = "listTeamReviews",
            summary = "List a team project's reviews",
            description = "Open reviews come first, then the others by when they sealed, else closed, newest first."
                    + " Current team members can read every review of the team.")
    @ApiResponse(responseCode = "200", description = "A page of the team's reviews")
    @ApiResponse(
            responseCode = "404",
            description = "No team project that the reader may read, or team mentoring is off in the workspace",
            content =
                    @Content(
                            mediaType = MediaType.APPLICATION_PROBLEM_JSON_VALUE,
                            schema = @Schema(implementation = ProblemDetail.class)))
    public CursorPageDTO<ReviewSummaryDTO> listTeamReviews(
            WorkspaceContext workspace,
            @PathVariable UUID teamProjectId,
            @RequestParam(required = false) @Nullable String cursor,
            @RequestParam(defaultValue = "25") @Min(1) @Max(100) int size) {
        return reviews.history(workspace.id(), teamProjectId, reader(), cursor, size);
    }

    @RateLimited(RateLimit.REVIEW_REQUEST)
    @PostMapping("/team-projects/{teamProjectId}/reviews")
    @Operation(
            operationId = "requestTeamReview",
            summary = "Ask for a review of your team's version",
            description = "A current member of the team asks for the review of a version that the team submitted, under"
                    + " the review setup that staff offered the team. Each version gets one review for each setup and"
                    + " set of practice versions: a repeat, or another member's request, returns that review. A review"
                    + " that failed or stopped partway can be asked for again.")
    @ApiResponse(responseCode = "200", description = "The review of the version")
    @ApiResponse(
            responseCode = "404",
            description =
                    "No version of a team project that the caller can ask a review for, no such review setup, or no"
                            + " review setup for the team",
            content =
                    @Content(
                            mediaType = MediaType.APPLICATION_PROBLEM_JSON_VALUE,
                            schema = @Schema(implementation = ProblemDetail.class)))
    @ApiResponse(
            responseCode = "422",
            description = "The version was withdrawn or has expired, or the workspace reviews no such work now. The"
                    + " problem type (review-refused or work-unreadable) and the label code name the cause, such as"
                    + " review.refused.version-ended or review.refused.team-ai-not-permitted. Accept codes that the"
                    + " client does not know",
            content =
                    @Content(
                            mediaType = MediaType.APPLICATION_PROBLEM_JSON_VALUE,
                            schema = @Schema(implementation = ProblemDetail.class)))
    @ApiResponse(
            responseCode = "409",
            description = "The team or the version changed while the request ran, so no review was started",
            content =
                    @Content(
                            mediaType = MediaType.APPLICATION_PROBLEM_JSON_VALUE,
                            schema = @Schema(implementation = ProblemDetail.class)))
    @ApiResponse(
            responseCode = "429",
            description = "The caller's hourly requests or the workspace's AI budget are used up",
            content =
                    @Content(
                            mediaType = MediaType.APPLICATION_PROBLEM_JSON_VALUE,
                            schema = @Schema(implementation = ProblemDetail.class)))
    @ApiResponse(
            responseCode = "503",
            description = "Hephaestus could not read the version (work-unreadable). Another attempt can pass, and"
                    + " no time is known",
            content =
                    @Content(
                            mediaType = MediaType.APPLICATION_PROBLEM_JSON_VALUE,
                            schema = @Schema(implementation = ProblemDetail.class)))
    public TeamReviewRequestedDTO requestTeamReview(
            WorkspaceContext workspace,
            @PathVariable UUID teamProjectId,
            @Valid @RequestBody TeamReviewRequestDTO body) {
        return new TeamReviewRequestedDTO(
                requests.request(workspace.id(), teamProjectId, reader(), body.versionId(), body.setupId()));
    }

    @GetMapping("/reviews/{reviewId}")
    @Operation(operationId = "getTeamReview", summary = "Get a review of your team project")
    @ApiResponse(responseCode = "200", description = "The review")
    @ApiResponse(
            responseCode = "404",
            description = "No review that the reader may read, or team mentoring is off in the workspace",
            content =
                    @Content(
                            mediaType = MediaType.APPLICATION_PROBLEM_JSON_VALUE,
                            schema = @Schema(implementation = ProblemDetail.class)))
    public ReviewDetailDTO getTeamReview(WorkspaceContext workspace, @PathVariable UUID reviewId) {
        return reviews.detail(workspace.id(), reviewId, reader());
    }

    private static long reader() {
        return SecurityUtils.getCurrentAccountId().orElseThrow();
    }
}
