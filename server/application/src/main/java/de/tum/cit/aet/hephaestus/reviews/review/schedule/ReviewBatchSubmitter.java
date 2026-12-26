package de.tum.cit.aet.hephaestus.reviews.review.schedule;

import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.reviews.review.ProductItemQuery;
import de.tum.cit.aet.hephaestus.reviews.review.ReviewRepository;
import de.tum.cit.aet.hephaestus.reviews.review.ReviewRequestRejected;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewBatchPauseReason;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewBatchSkipReason;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewKind;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewRequest;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewService;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewStatus;
import de.tum.cit.aet.hephaestus.work.registry.ScanScopes;
import de.tum.cit.aet.hephaestus.work.spi.ItemCaptureCode;
import de.tum.cit.aet.hephaestus.work.spi.ItemCaptureException;
import de.tum.cit.aet.hephaestus.work.spi.ReviewRequestReason;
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

        record Skipped(ReviewBatchSkipReason reason) implements SubmissionOutcome {}

        record Deferred() implements SubmissionOutcome {}

        record Paused(ReviewBatchPauseReason reason) implements SubmissionOutcome {}
    }

    private final ProductItemQuery items;
    private final ReviewService reviews;
    private final ReviewRepository ledger;
    private final ScanScopes scanScopes;

    /** Not transactional: a scan's request pins the repository, which fetches its mirror, outside any transaction. */
    public SubmissionOutcome offer(ReviewBatch batch, long itemId, @Nullable BigDecimal budgetUsd) {
        var item = items.find(batch.getWorkspaceId(), itemId).orElse(null);
        if (item == null) return new SubmissionOutcome.Skipped(ReviewBatchSkipReason.ITEM_NOT_VISIBLE);
        ReviewKind kind = scanScopes.contains(item.kind()) ? ReviewKind.SCAN : ReviewKind.ITEM;
        if (ledger.existsByWorkspaceIdAndBatchIdAndItemIdAndStatusNot(
                batch.getWorkspaceId(), batch.getId(), itemId, ReviewStatus.CANCELLED))
            return new SubmissionOutcome.Submitted();
        // The provider paused the tool, so nobody can read the work: the batch keeps its place and asks again later.
        if (items.toolPaused(item)) return new SubmissionOutcome.Deferred();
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
                // The work or the practices changed while the request read the work, or an erasure ran: the next tick
                // tries
                // again.
                case SCAN_ACTIVE, VERSION_CHANGED, PRACTICES_CHANGED, ERASURE_RUNNING ->
                    new SubmissionOutcome.Deferred();
                case SOURCE_UNAVAILABLE -> new SubmissionOutcome.Skipped(ReviewBatchSkipReason.SOURCE_UNAVAILABLE);
                case REQUEST_CONFLICT -> new SubmissionOutcome.Skipped(ReviewBatchSkipReason.REQUEST_CONFLICT);
                case REF_UNSUPPORTED -> new SubmissionOutcome.Skipped(ReviewBatchSkipReason.REF_UNSUPPORTED);
                // The pause can start after the check above, and then the commits are unread and not unreadable.
                case ITEM_INELIGIBLE ->
                    refusal.eventReason() == ReviewRequestReason.COMMITS_UNREADABLE && items.toolPaused(item)
                            ? new SubmissionOutcome.Deferred()
                            : new SubmissionOutcome.Skipped(ineligibleReason(refusal.eventReason()));
                case TRIAL_ACTIVE -> throw new IllegalStateException("Only a trial counts the active trials", refusal);
                case SETUP_UNAVAILABLE, SETUP_UNSUPPORTED ->
                    throw new IllegalStateException("A batch review has no review setup", refusal);
                case MEMBER_AI_DECLINED, REQUESTER_QUOTA_EXHAUSTED ->
                    throw new IllegalStateException("A batch review has no requester", refusal);
            };
        } catch (ItemCaptureException unread) {
            // The pause started after the check above.
            if (unread.code() == ItemCaptureCode.SOURCE_NOT_READY && items.toolPaused(item))
                return new SubmissionOutcome.Deferred();
            throw unread;
        }
        return new SubmissionOutcome.Submitted();
    }

    private static ReviewBatchSkipReason ineligibleReason(@Nullable ReviewRequestReason reason) {
        return switch (reason) {
            case BOT_AUTHOR -> ReviewBatchSkipReason.BOT_AUTHOR;
            case BOT_REVIEWER -> ReviewBatchSkipReason.BOT_REVIEWER;
            case GATE_WITHHELD -> ReviewBatchSkipReason.GATE_WITHHELD;
            case ITEM_NOT_VISIBLE -> ReviewBatchSkipReason.ITEM_NOT_VISIBLE;
            case NO_ACTIVE_PRACTICE, MEMBER_AI_DECLINED -> ReviewBatchSkipReason.NO_ACTIVE_PRACTICE;
            case OUT_OF_REVIEW_SCOPE -> ReviewBatchSkipReason.OUT_OF_REVIEW_SCOPE;
            case PRACTICES_DISABLED -> ReviewBatchSkipReason.PRACTICES_DISABLED;
            case COMMITS_UNREADABLE -> ReviewBatchSkipReason.SOURCE_UNAVAILABLE;
            case null, default -> ReviewBatchSkipReason.ITEM_INELIGIBLE;
        };
    }
}
