package de.tum.cit.aet.hephaestus.reviews.practices.review.schedule;

import de.tum.cit.aet.hephaestus.core.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.integration.core.framework.ScanScopes;
import de.tum.cit.aet.hephaestus.reviews.practices.review.ProductItemQuery;
import de.tum.cit.aet.hephaestus.reviews.practices.review.ReviewRepository;
import de.tum.cit.aet.hephaestus.reviews.practices.review.ReviewRequestRejected;
import de.tum.cit.aet.hephaestus.reviews.practices.spi.ReviewBatchPauseReason;
import de.tum.cit.aet.hephaestus.reviews.practices.spi.ReviewKind;
import de.tum.cit.aet.hephaestus.reviews.practices.spi.ReviewRequest;
import de.tum.cit.aet.hephaestus.reviews.practices.spi.ReviewService;
import de.tum.cit.aet.hephaestus.reviews.practices.spi.ReviewStatus;
import java.math.BigDecimal;
import java.util.List;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.stereotype.Service;

@Service
@ConditionalOnServerRole
@RequiredArgsConstructor
public class ReviewBatchSubmitter {
    public sealed interface SubmissionOutcome {
        record Submitted() implements SubmissionOutcome {}

        record Skipped() implements SubmissionOutcome {}

        record Deferred() implements SubmissionOutcome {}

        record Paused(ReviewBatchPauseReason reason) implements SubmissionOutcome {}
    }

    private final ProductItemQuery items;
    private final ReviewService reviews;
    private final ReviewRepository ledger;
    private final ScanScopes scanScopes;

    /** Not transactional: a scan's request pins the repository, which fetches its mirror, outside any transaction. */
    public SubmissionOutcome offer(ReviewBatch batch, long itemId, @Nullable BigDecimal budgetUsd) {
        var item = items.find(batch.getWorkspaceId(), itemId);
        if (item.isEmpty()) return new SubmissionOutcome.Skipped();
        ReviewKind kind = scanScopes.contains(item.orElseThrow().kind()) ? ReviewKind.SCAN : ReviewKind.ITEM;
        if (ledger.existsByWorkspaceIdAndBatchIdAndItemIdAndStatusNot(
                batch.getWorkspaceId(), batch.getId(), itemId, ReviewStatus.CANCELLED))
            return new SubmissionOutcome.Submitted();
        try {
            reviews.request(ReviewRequest.builder()
                    .workspaceId(batch.getWorkspaceId())
                    .itemId(itemId)
                    .kind(kind)
                    .origin(ReviewBatchOrigins.origin(batch))
                    .batchId(batch.getId())
                    .budgetUsd(budgetUsd)
                    .practiceIds(List.of())
                    .reuse(true)
                    .build());
        } catch (ReviewRequestRejected refusal) {
            return switch (refusal.reason()) {
                case BUDGET_UNAVAILABLE -> new SubmissionOutcome.Paused(ReviewBatchPauseReason.BUDGET_EXHAUSTED);
                case WORKSPACE_INACTIVE -> new SubmissionOutcome.Paused(ReviewBatchPauseReason.WORKSPACE_UNAVAILABLE);
                case MODEL_UNAVAILABLE -> new SubmissionOutcome.Paused(ReviewBatchPauseReason.REVIEW_MODEL_UNBOUND);
                // The work or the practices changed while the request read the work: the next tick tries again.
                case SCAN_ACTIVE, VERSION_CHANGED, PRACTICES_CHANGED -> new SubmissionOutcome.Deferred();
                // One person's AI choice leaves out that person's work. The batch goes on with the next item.
                case SOURCE_UNAVAILABLE, ITEM_INELIGIBLE, REQUEST_CONFLICT, REF_UNSUPPORTED, MEMBER_AI_DECLINED ->
                    new SubmissionOutcome.Skipped();
                case TRIAL_ACTIVE -> throw new IllegalStateException("Only a trial counts the active trials", refusal);
                case SETUP_UNAVAILABLE, SETUP_UNSUPPORTED ->
                    throw new IllegalStateException("A batch review has no review setup", refusal);
                case REQUESTER_QUOTA_EXHAUSTED ->
                    throw new IllegalStateException("A batch review has no requester", refusal);
            };
        }
        return new SubmissionOutcome.Submitted();
    }
}
