package de.tum.cit.aet.hephaestus.reviews.history;

import de.tum.cit.aet.hephaestus.accounts.account.access.RateLimit;
import de.tum.cit.aet.hephaestus.accounts.account.access.RateLimitExempt;
import de.tum.cit.aet.hephaestus.accounts.account.access.RateLimited;
import de.tum.cit.aet.hephaestus.accounts.account.access.SecurityUtils;
import de.tum.cit.aet.hephaestus.organizations.workspaces.authorization.RequireAtLeastWorkspaceAdmin;
import de.tum.cit.aet.hephaestus.organizations.workspaces.context.TeamOnly;
import de.tum.cit.aet.hephaestus.organizations.workspaces.context.WorkspaceContext;
import de.tum.cit.aet.hephaestus.organizations.workspaces.context.WorkspaceScopedController;
import de.tum.cit.aet.hephaestus.platform.audit.AuditExempt;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.PersonAct;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.platform.web.OffsetPageDTO;
import de.tum.cit.aet.hephaestus.reviews.checks.spi.ReviewListSort;
import de.tum.cit.aet.hephaestus.reviews.history.dto.ReviewTabCountsDTO;
import de.tum.cit.aet.hephaestus.reviews.review.spi.ReviewStatus;
import de.tum.cit.aet.hephaestus.reviews.runs.ReviewFilterParams;
import de.tum.cit.aet.hephaestus.reviews.runs.ReviewSummaryQueryService;
import de.tum.cit.aet.hephaestus.reviews.runs.TrialComparisons;
import de.tum.cit.aet.hephaestus.reviews.runs.dto.ReviewDTO;
import de.tum.cit.aet.hephaestus.reviews.runs.dto.ReviewSummaryDTO;
import de.tum.cit.aet.hephaestus.reviews.runs.reviewoutput.ReviewCheckQueryService;
import de.tum.cit.aet.hephaestus.reviews.runs.spi.ReviewService;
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
import org.springdoc.core.annotations.ParameterObject;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Sort;
import org.springframework.http.MediaType;
import org.springframework.http.ProblemDetail;
import org.springframework.http.ResponseEntity;
import org.springframework.validation.annotation.Validated;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;

@ConditionalOnServerRole
@WorkspaceScopedController
@TeamOnly
@RequestMapping("/practices/reviews")
@Tag(name = "Practice reviews")
@RequiredArgsConstructor
@Validated
@RequireAtLeastWorkspaceAdmin
public class ReviewSummaryController {

    private final ReviewSummaryQueryService queryService;
    private final ReviewService reviews;
    private final ReviewCheckQueryService checks;
    private final ReviewFeedbackTabCount feedback;
    private final TrialComparisons comparisons;

    @RateLimitExempt(reason = "stops a review and starts none")
    @PostMapping("/{reviewId}/cancel")
    @Operation(operationId = "cancelReview", summary = "Cancel a practice review")
    @AuditExempt(reason = "This operation changes execution state recorded on the review, not configuration or access")
    @ApiResponse(responseCode = "200", description = "Completed")
    @ApiResponse(responseCode = "202", description = "Accepted")
    @ApiResponse(responseCode = "204", description = "Saved trial cancellation handled", content = @Content)
    public ResponseEntity<ReviewDTO> cancelReview(WorkspaceContext context, @PathVariable UUID reviewId) {
        var review = queryService.requireForTrialReader(
                context.id(), reviewId, SecurityUtils.getCurrentAccountId().orElseThrow());
        if (review.isSavedTrial()) {
            comparisons.cancelTrial(PersonAct.fromPrincipal(), context.id(), reviewId);
            return ResponseEntity.noContent().build();
        }
        reviews.cancel(context.id(), reviewId);
        var cancelled = queryService.view(context.id(), reviewId);
        return ResponseEntity.status(
                        cancelled.status() == ReviewStatus.QUEUED || cancelled.status() == ReviewStatus.RUNNING
                                ? 202
                                : 200)
                .body(cancelled);
    }

    @RateLimited(RateLimit.WORK_READ)
    @GetMapping
    @Operation(
            summary = "List practice reviews with check and feedback outcomes",
            description = "Reviews are ordered by when they were created, newest first unless sort is OLDEST."
                    + " queueState keeps the reviews that wait or run now, as the queue counts them.",
            operationId = "listReviews")
    @ApiResponse(responseCode = "200", description = "Paginated review summaries returned")
    @ApiResponse(
            responseCode = "400",
            description = "Invalid filter or pagination",
            content =
                    @Content(
                            mediaType = MediaType.APPLICATION_PROBLEM_JSON_VALUE,
                            schema = @Schema(implementation = ProblemDetail.class)))
    public ResponseEntity<OffsetPageDTO<ReviewSummaryDTO>> listReviews(
            WorkspaceContext workspaceContext,
            @RequestParam(defaultValue = "0") @Min(0) int page,
            @RequestParam(defaultValue = "25") @Min(1) @Max(100) int size,
            @Valid @ParameterObject ReviewFilterParams filter) {
        // The native query orders the rows; the sort here keeps the page's sort metadata truthful.
        Sort.Direction direction = filter.sort() == ReviewListSort.OLDEST ? Sort.Direction.ASC : Sort.Direction.DESC;
        PageRequest pageable = PageRequest.of(page, size, Sort.by(direction, "createdAt", "id"));
        return ResponseEntity.ok(
                OffsetPageDTO.from(queryService.list(workspaceContext.id(), filter.validated(), pageable)));
    }

    @GetMapping("/tab-counts")
    @Operation(operationId = "getReviewTabCounts", summary = "Count the rows in each Practice reviews tab")
    public ReviewTabCountsDTO tabCounts(
            WorkspaceContext ws, @Valid @ParameterObject ReviewTabCountFilterParams filter) {
        var problems = filter.problems();
        return new ReviewTabCountsDTO(
                queryService.count(ws.id(), filter.reviews()),
                checks.countChecks(ws.id(), filter.checks()),
                checks.countProblems(ws.id(), problems.toCheckFilter(), problems.toProblemFilter()),
                feedback.count(ws.id(), filter.feedback()));
    }
}
