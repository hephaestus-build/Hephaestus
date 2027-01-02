package de.tum.cit.aet.hephaestus.reviews.triggers;

import de.tum.cit.aet.hephaestus.organizations.workspaces.spi.WorkspaceQueries;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.reviews.evidence.spi.ReviewFreshness;
import de.tum.cit.aet.hephaestus.reviews.requests.spi.ReviewStart;
import de.tum.cit.aet.hephaestus.reviews.review.ReviewRequestTransactions;
import de.tum.cit.aet.hephaestus.reviews.review.spi.Currentness;
import de.tum.cit.aet.hephaestus.reviews.review.spi.ReviewCancellationRequested;
import de.tum.cit.aet.hephaestus.reviews.runs.ReviewRepository;
import lombok.RequiredArgsConstructor;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.stereotype.Component;

@Component
@ConditionalOnServerRole
@RequiredArgsConstructor
public class ReviewReplacement {
    private final ReviewRepository reviewRows;
    private final WorkspaceQueries workspaces;
    private final ReviewRequestTransactions transactions;
    private final ReviewStart starts;
    private final ReviewFreshness freshness;
    private final ApplicationEventPublisher publisher;

    /**
     * Ends each queued event review of the item that this window's occasions replace because its sources moved, before
     * the window asks for its own review. Otherwise the stale review would hold the window until its claim, and the
     * newer occasion would join the queue only then. Its queued job ends without a claim. The sources are read first,
     * with no lock; the replacement checks them again under the workspace lock.
     */
    void replaceMoved(long workspaceId, long itemId) {
        var moved = reviewRows.findQueuedEventReviewIds(workspaceId, itemId).stream()
                .filter(reviewId -> freshness.capturedCurrentness(workspaceId, reviewId) == Currentness.STALE)
                .toList();
        if (moved.isEmpty()) return;
        transactions.run(() -> {
            lockWorkspace(workspaceId);
            // An erasure locks the reviews of its work before the workspace row, so nobody waits for it here. It ends
            // those reviews itself. One of other work is replaced at its claim, or when the event is offered again.
            if (!transactions.tryShareContext(workspaceId)) return;
            for (var reviewId : moved) {
                var stop = starts.replaceByNewerOccasion(workspaceId, reviewId);
                if (stop != null) publisher.publishEvent(new ReviewCancellationRequested(reviewId, workspaceId, stop));
            }
        });
    }

    private void lockWorkspace(long workspaceId) {
        if (workspaces.findByIdForUpdate(workspaceId).isEmpty())
            throw new IllegalStateException("The event workspace no longer exists");
    }
}
