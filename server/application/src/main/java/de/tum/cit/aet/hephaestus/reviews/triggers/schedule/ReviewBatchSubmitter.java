package de.tum.cit.aet.hephaestus.reviews.triggers.schedule;

import de.tum.cit.aet.hephaestus.context.entities.items.spi.ItemCaptureCode;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.ItemCaptureException;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.ReviewRequestReason;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.reviews.checks.spi.ReviewStatus;
import de.tum.cit.aet.hephaestus.reviews.runs.ProductItemQuery;
import de.tum.cit.aet.hephaestus.reviews.runs.ReviewRepository;
import de.tum.cit.aet.hephaestus.reviews.runs.ReviewRequestRejected;
import de.tum.cit.aet.hephaestus.reviews.runs.spi.ReviewKind;
import de.tum.cit.aet.hephaestus.reviews.runs.spi.ReviewRequest;
import de.tum.cit.aet.hephaestus.reviews.runs.spi.ReviewService;
import de.tum.cit.aet.hephaestus.reviews.triggers.spi.ReviewBatchPauseReason;
import de.tum.cit.aet.hephaestus.reviews.triggers.spi.ReviewBatchSkipReason;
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

    public SubmissionOutcome offer(ReviewBatch batch, long itemId) {
        var item = items.find(batch.getWorkspaceId(), itemId).orElse(null);
        if (item == null) return new SubmissionOutcome.Skipped(ReviewBatchSkipReason.ITEM_NOT_VISIBLE);
        if (ledger.existsByWorkspaceIdAndBatchIdAndItemIdAndStatusNot(
                batch.getWorkspaceId(), batch.getId(), itemId, ReviewStatus.CANCELLED))
            return new SubmissionOutcome.Submitted();
        // The provider paused the tool, so nobody can read the work: the batch keeps its place and asks again later.
        if (items.toolPaused(item)) return new SubmissionOutcome.Deferred();
        try {
            reviews.request(ReviewRequest.builder()
                    .workspaceId(batch.getWorkspaceId())
                    .itemId(itemId)
                    .kind(ReviewKind.ITEM)
                    .origin(ReviewBatchOrigins.origin(batch))
                    .batchId(batch.getId())
                    .practiceIds(List.of())
                    .build());
        } catch (ReviewRequestRejected refusal) {
            return switch (refusal.reason()) {
                case BUDGET_UNAVAILABLE -> new SubmissionOutcome.Paused(ReviewBatchPauseReason.BUDGET_EXHAUSTED);
                case WORKSPACE_INACTIVE -> new SubmissionOutcome.Paused(ReviewBatchPauseReason.WORKSPACE_UNAVAILABLE);
                case MODEL_UNAVAILABLE -> new SubmissionOutcome.Paused(ReviewBatchPauseReason.REVIEW_MODEL_UNBOUND);
                case VERSION_CHANGED, PRACTICES_CHANGED, ERASURE_RUNNING -> new SubmissionOutcome.Deferred();
                case REQUEST_CONFLICT -> new SubmissionOutcome.Skipped(ReviewBatchSkipReason.REQUEST_CONFLICT);
                // The pause can start after the check above, and then the commits are unread and not unreadable.
                case ITEM_INELIGIBLE ->
                    refusal.eventReason() == ReviewRequestReason.COMMITS_UNREADABLE && items.toolPaused(item)
                            ? new SubmissionOutcome.Deferred()
                            : new SubmissionOutcome.Skipped(ineligibleReason(refusal.eventReason()));
                case TRIAL_ACTIVE -> throw new IllegalStateException("Only a trial counts the active trials", refusal);
                case LOOKS_USED -> throw new IllegalStateException("Only a session counts its looks", refusal);
                case MEMBER_AI_DECLINED, MEMBER_AI_NOT_CHOSEN, REQUESTER_QUOTA_EXHAUSTED ->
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
