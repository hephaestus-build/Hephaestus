package de.tum.cit.aet.hephaestus.reviews.review;

import de.tum.cit.aet.hephaestus.accounts.privacy.spi.OwnerScope;
import de.tum.cit.aet.hephaestus.agentruns.practice.ReviewEngineBuild;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.reviews.context.AttemptCopyReceipts;
import de.tum.cit.aet.hephaestus.reviews.job.ReviewJobCancellationReason;
import de.tum.cit.aet.hephaestus.reviews.job.ReviewJobLifecycleService;
import de.tum.cit.aet.hephaestus.reviews.review.model.Review;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewMethod;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewRuntimeQuery;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewStatus;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewStopReason;
import java.time.Clock;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

/** A review ends on the engine build that started it, or it ends with {@link ReviewStopReason#ENGINE_CHANGED}. */
@Component
@ConditionalOnServerRole
@RequiredArgsConstructor
@OwnerScope.StoredOwnerOperation
public class ReviewEngines {
    private static final String BUILD = ReviewEngineBuild.CURRENT.digest();

    private final AttemptCopyReceipts receipts;
    private final ReviewRepository reviews;
    private final ReviewRuntimeQuery runtime;
    private final ReviewJobLifecycleService jobs;
    private final ReviewClosure closure;
    private final Clock clock;
    private final ReviewPracticeRepository practices;
    private final OwnerScope owners;

    public enum Check {
        /** This build started the review, or none did. */
        SAME,
        /** Another build started it, and it has ended now. */
        ENDED,
        /** Another build started it, and an erasure holds the copies now. Nothing changed. */
        BUSY
    }

    /**
     * Records the build at the first real start, including the inventory of a scan, under the parent lock. A later start
     * keeps it: {@link #check} ends an unfinished review that another build started. Feedback for an item goes before its seal.
     */
    void pin(Review review) {
        if (review.getEngineBuild() != null) return;
        review.setEngineBuild(BUILD);
        for (var practice : practices.lockAssignments(review.getWorkspaceId(), review.getId())) {
            var method = practice.getMethod();
            if (method != null)
                practice.setMethod(new ReviewMethod(method.epoch(), method.modelDigest(), method.models(), BUILD));
        }
    }

    /** Ends the review if another build started it. The caller holds the review, so this does not wait for an erasure. */
    public Check check(long workspaceId, UUID reviewId) {
        var review = reviews.lockByIdAndWorkspaceId(reviewId, workspaceId).orElseThrow();
        var started = review.getEngineBuild();
        if (started == null || started.equals(BUILD)) return Check.SAME;
        if (!receipts.tryHoldCopyAdmission()) return Check.BUSY;
        owners.ofWorkspaceJob(workspaceId);
        for (var job : runtime.activeJobIds(workspaceId, reviewId))
            jobs.cancelIfActive(workspaceId, job, ReviewJobCancellationReason.REVIEW_ENDED);
        // Cancelling a job clears the persistence context. The transaction still holds the parent lock.
        var locked = reviews.lockByIdAndWorkspaceId(reviewId, workspaceId).orElseThrow();
        if (locked.getStatus().isTerminal()) locked.stopResumed();
        else closure.close(locked, ReviewStatus.CANCELLED, ReviewStopReason.ENGINE_CHANGED, clock.instant());
        closure.stopOpenFeedback(locked);
        return Check.ENDED;
    }
}
