package de.tum.cit.aet.hephaestus.reviews.job;

import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.platform.runtime.RuntimeRole;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewAssignmentQuery;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewCompletion;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewQueue;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewRequested;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewService;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewStatus;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewStopReason;
import java.time.Instant;
import lombok.RequiredArgsConstructor;
import org.springframework.boot.autoconfigure.condition.ConditionalOnBooleanProperty;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Component;
import org.springframework.transaction.event.TransactionPhase;
import org.springframework.transaction.event.TransactionalEventListener;

/** Queues item execution before the request transaction commits. The parent starts when a server claims its job. */
@Component
@ConditionalOnServerRole
@ConditionalOnBooleanProperty(RuntimeRole.AGENT_ENABLED_PROPERTY)
@ConditionalOnProperty(name = "hephaestus.runtime.url", havingValue = "false", matchIfMissing = true)
@RequiredArgsConstructor
public class ReviewJobEventListener {
    private final ReviewService reviews;
    private final ReviewQueue queue;
    private final ReviewAssignmentQuery assignments;

    @TransactionalEventListener(phase = TransactionPhase.BEFORE_COMMIT)
    public void onReviewRequested(ReviewRequested event) {
        var review = reviews.find(event.workspaceId(), event.reviewId())
                .orElseThrow(() -> new IllegalStateException("The requested review is unavailable"));
        if (review.kind().checksOneItem()) {
            var selected = assignments.executable(
                    review.workspaceId(), review.id(), review.item().itemId());
            if (selected.isEmpty()) {
                var now = Instant.now();
                reviews.complete(
                        review.workspaceId(),
                        review.id(),
                        new ReviewCompletion(ReviewStatus.PARTIAL, ReviewStopReason.READINESS_REFUSED, now, now));
                return;
            }
            queue.enqueue(review, review.item().itemId(), selected);
        }
    }
}
