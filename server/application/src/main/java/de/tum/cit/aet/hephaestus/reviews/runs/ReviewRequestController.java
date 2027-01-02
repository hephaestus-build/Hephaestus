package de.tum.cit.aet.hephaestus.reviews.runs;

import de.tum.cit.aet.hephaestus.accounts.account.access.RateLimit;
import de.tum.cit.aet.hephaestus.accounts.account.access.RateLimited;
import de.tum.cit.aet.hephaestus.accounts.account.access.SecurityUtils;
import de.tum.cit.aet.hephaestus.organizations.workspaces.context.TeamOnly;
import de.tum.cit.aet.hephaestus.organizations.workspaces.context.WorkspaceContext;
import de.tum.cit.aet.hephaestus.organizations.workspaces.context.WorkspaceScopedController;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.reviews.requests.dto.CreateReviewRequestDTO;
import de.tum.cit.aet.hephaestus.reviews.requests.dto.ReviewRequestOutcomeDTO;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.media.Content;
import io.swagger.v3.oas.annotations.media.Schema;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.http.ProblemDetail;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;

@ConditionalOnServerRole
@WorkspaceScopedController
@TeamOnly
@RequestMapping("/practices/review-requests")
@RequiredArgsConstructor
public class ReviewRequestController {
    private final ReviewRequestService requests;

    @RateLimited(RateLimit.REVIEW_REQUEST)
    @PostMapping
    @PreAuthorize("@workspaceSecure.isMember()")
    @Operation(operationId = "requestReview", summary = "Ask for a review of an item")
    @ApiResponse(
            responseCode = "200",
            description = "What happened to the request, and the review that it started",
            content = @Content(schema = @Schema(implementation = ReviewRequestOutcomeDTO.class)))
    @ApiResponse(
            responseCode = "422",
            description = "Hephaestus cannot review this item. The problem type and the label code name the cause."
                    + " review-refused: review.refused.no-practice, review.refused.workspace-inactive,"
                    + " review.refused.practices-disabled, review.refused.requested-reviews-disabled,"
                    + " review.refused.practices-not-eligible, review.refused.out-of-review-scope,"
                    + " review.refused.bot-work, review.refused.commit-author-unknown,"
                    + " review.refused.commits-unreadable, review.refused.no-ai-choice or review.refused.own-ai-choice. work-unreadable:"
                    + " work-unreadable.item-removed, work-unreadable.item-not-visible,"
                    + " work-unreadable.version-unavailable, work-unreadable.source-too-large or"
                    + " work-unreadable.unreadable-file-kind. Accept codes that the client does not know",
            content = @Content(schema = @Schema(implementation = ProblemDetail.class)))
    @ApiResponse(
            responseCode = "503",
            description = "Hephaestus could not read the work (work-unreadable): work-unreadable.source-not-ready,"
                    + " work-unreadable.capture-failed or work-unreadable.checkout-unverified. Another attempt can"
                    + " pass, and no time is known",
            content = @Content(schema = @Schema(implementation = ProblemDetail.class)))
    public ResponseEntity<ReviewRequestOutcomeDTO> requestReview(
            WorkspaceContext context, @Valid @RequestBody CreateReviewRequestDTO request) {
        return ResponseEntity.ok(requests.request(
                context.id(),
                Long.parseLong(request.itemId()),
                SecurityUtils.getCurrentAccountId().orElseThrow(),
                request.question()));
    }
}
