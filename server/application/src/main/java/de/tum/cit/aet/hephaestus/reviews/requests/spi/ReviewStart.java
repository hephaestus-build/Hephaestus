package de.tum.cit.aet.hephaestus.reviews.requests.spi;

import de.tum.cit.aet.hephaestus.reviews.review.spi.ReviewStopReason;
import java.util.UUID;
import org.jspecify.annotations.Nullable;

/** Parent review lock and start transition shared by inventory and job claims. */
public interface ReviewStart {
    /**
     * Locks the workspace's review before the caller locks its job. Returns false for a terminal or cancelled
     * review. Otherwise starts a queued review, or retains a running review. The caller's transaction must include
     * the job claim; it must roll back if no job is claimed.
     */
    boolean start(long workspaceId, UUID reviewId);

    /**
     * Ends a queued event review whose work has moved: a newer occasion of the item that joins a window waits at another
     * version. Its practices end withheld as {@code REPLACED}, and the next readiness edge of the item selects them again.
     * When every newer occasion continues, a practice in feedback mode Off that those occasions leave out until a
     * milestone ends as {@code SOURCES_MOVED} instead, and the review too when that holds for each of its practices.
     * The caller's transaction holds the parent's lock and must cancel the job in the same commit.
     *
     * @return the review's stop reason when it ended here ({@code REPLACED} or {@code SOURCES_MOVED}), or null
     */
    @Nullable
    ReviewStopReason replaceByNewerOccasion(long workspaceId, UUID reviewId);

    /**
     * Ends a queued event review, before it starts, when what changed around it left it without a
     * purpose. First it asks {@link #replaceByNewerOccasion}. When that ends nothing, it ends a review that is provably
     * obsolete. The review scope no longer covers its work, or the person of each listed practice: each ends withheld
     * {@code OUTSIDE_REVIEW_SCOPE}, as admission would withhold it after the run, and the review ends with
     * {@code STALE_ROLLOUT_REVISION}. No other review setting ends a review. Or a newer review of the item measured
     * each listed practice or can still measure it: each ends withheld {@code REPLACED}, and the next readiness edge
     * selects one again if that newer review ends without measuring it. Moved sources alone end nothing: the run
     * captures them again. A person's request, a trial, a scheduled or backfill review, a started review and a review
     * in an inactive workspace are never ended here. The caller's transaction holds the parent's lock and must cancel
     * the job in the same commit.
     *
     * @return the review's stop reason when it ended here, or null when it runs
     */
    @Nullable
    ReviewStopReason endIfUnwanted(long workspaceId, UUID reviewId);
}
