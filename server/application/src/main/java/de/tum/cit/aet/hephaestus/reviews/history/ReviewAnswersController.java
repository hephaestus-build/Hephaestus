package de.tum.cit.aet.hephaestus.reviews.history;

import de.tum.cit.aet.hephaestus.accounts.account.access.RateLimit;
import de.tum.cit.aet.hephaestus.accounts.account.access.RateLimited;
import de.tum.cit.aet.hephaestus.accounts.account.access.RecentSignInExempt;
import de.tum.cit.aet.hephaestus.accounts.account.access.SecurityUtils;
import de.tum.cit.aet.hephaestus.organizations.workspaces.authorization.RequireAtLeastWorkspaceAdmin;
import de.tum.cit.aet.hephaestus.organizations.workspaces.context.TeamOnly;
import de.tum.cit.aet.hephaestus.organizations.workspaces.context.WorkspaceContext;
import de.tum.cit.aet.hephaestus.organizations.workspaces.context.WorkspaceScopedController;
import de.tum.cit.aet.hephaestus.platform.audit.AuditExempt;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.reviews.checks.dto.ReviewAnswersDTO;
import de.tum.cit.aet.hephaestus.reviews.disputes.dto.DisputeDecisionRequestDTO;
import de.tum.cit.aet.hephaestus.reviews.disputes.dto.DisputeRequestDTO;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.http.CacheControl;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.ResponseStatus;

// Membership alone is insufficient: ReviewAnswersService asks the tool whether this member can open the work.
@ConditionalOnServerRole
@WorkspaceScopedController
@TeamOnly
@RequestMapping("/practices/reviews")
@Tag(name = "Review answers", description = "What a review answered about one piece of work, and disagreement with it")
@RequiredArgsConstructor
public class ReviewAnswersController {
    private final ReviewAnswersService answers;
    private final ReviewComparisons comparisons;

    @RateLimited(RateLimit.WORK_READ)
    @GetMapping("/{reviewId}/comparison")
    @Operation(
            operationId = "getReviewComparison",
            summary = "See what changed since the previous review",
            description = "Each Workflow compares its answers and findings with its previous review of the same work."
                    + " You must be able to open the work. Each question shows up to 50 changes.")
    public ResponseEntity<ReviewComparisonDTO> comparison(WorkspaceContext workspace, @PathVariable UUID reviewId) {
        return ResponseEntity.ok()
                .cacheControl(CacheControl.noStore())
                .body(comparisons.read(workspace.id(), reader(), reviewId));
    }

    @RateLimited(RateLimit.WORK_READ)
    @GetMapping("/{reviewId}/answers")
    @Operation(
            operationId = "getReviewAnswers",
            summary = "Read the answers of a review",
            description =
                    "Each question with its answers and with the work that has none, the findings, and what people said"
                            + " against them. Who can open the work can read them. A quote from work that the reader cannot"
                            + " open has no words.")
    public ResponseEntity<ReviewAnswersDTO> answers(WorkspaceContext workspace, @PathVariable UUID reviewId) {
        return ResponseEntity.ok()
                .cacheControl(CacheControl.noStore())
                .body(answers.read(workspace.id(), reader(), reviewId));
    }

    @RateLimited(RateLimit.PROVIDER_CALL)
    @PostMapping("/disputes")
    @ResponseStatus(HttpStatus.CREATED)
    @AuditExempt(reason = "The dispute records its author and reason")
    @Operation(operationId = "disputeReviewAnswer", summary = "Disagree with an answer or a finding")
    public void dispute(WorkspaceContext workspace, @Valid @RequestBody DisputeRequestDTO request) {
        answers.dispute(workspace.id(), reader(), request);
    }

    @RateLimited(RateLimit.PROVIDER_CALL)
    @PatchMapping("/disputes/{disputeId}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    @RequireAtLeastWorkspaceAdmin
    @AuditExempt(reason = "The dispute records who decided, when and why")
    @Operation(
            operationId = "decideReviewDispute",
            summary = "Decide about a disagreement",
            description = "A correction takes the place of the answer until the work changes.")
    public void decide(
            WorkspaceContext workspace,
            @PathVariable UUID disputeId,
            @Valid @RequestBody DisputeDecisionRequestDTO request) {
        answers.decide(workspace.id(), reader(), disputeId, request);
    }

    @DeleteMapping("/disputes/{disputeId}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    @AuditExempt(reason = "A person takes back their own words")
    @RecentSignInExempt(reason = "The person can write the same disagreement again")
    @Operation(
            operationId = "withdrawReviewDispute",
            summary = "Take back a disagreement",
            description = "Only the person who wrote it can take it back, until an admin has decided.")
    public void withdraw(WorkspaceContext workspace, @PathVariable UUID disputeId) {
        answers.withdraw(workspace.id(), reader(), disputeId);
    }

    private static long reader() {
        return SecurityUtils.getCurrentAccountId().orElseThrow();
    }
}
