package de.tum.cit.aet.hephaestus.reviews.spi;

import java.util.UUID;
import org.jspecify.annotations.Nullable;

/** Parent review lock and start transition shared by inventory and job claims. */
public interface ReviewStart {
    /**
     * Locks the workspace's review before the caller locks its job. Returns false for a terminal or cancelled
     * review. Otherwise starts a queued review, or retains a running review. The caller's transaction must include
     * the job claim; it must roll back if no job is claimed.
     */
    boolean compose(long workspaceId, UUID reviewId);

    boolean start(long workspaceId, UUID reviewId);

    /**
     * Turns a running review back to queued when its job goes back to the queue: nothing of it runs until the next
     * claim starts it again. A review in any other state stays as it is. The caller's transaction requeues the job and
     * locked the review before the job.
     */
    void requeue(long workspaceId, UUID reviewId);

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
     * Why the review was cancelled, read under the parent's lock: the stop reason of a cancelled review, {@code CANCELLED}
     * when a person asked to cancel it and it has not closed yet, or null otherwise. A job that finds its review ended
     * takes the job reason of that stop.
     */
    @Nullable
    ReviewStopReason stopReason(long workspaceId, UUID reviewId);

    /**
     * Ends a queued event review, before its claim spends a sandbox, when it is provably obsolete. The review
     * scope no longer covers its work, or the person of each listed practice: each ends withheld
     * {@code OUTSIDE_REVIEW_SCOPE}, as admission would withhold it after the run, and the review ends with
     * {@code STALE_ROLLOUT_REVISION}. No other review setting ends a review. Or a newer review of the item measured
     * each listed practice or can still measure it:
     * each ends withheld {@code REPLACED}, and the next readiness edge selects one again if that newer review ends
     * without measuring it. Moved sources alone end nothing: the run captures them again. A person's request, a trial,
     * a scheduled or backfill review, a started review and a review in an inactive workspace are never ended here. The
     * caller's transaction holds the parent's lock and must cancel the job in the same commit.
     *
     * @return the review's stop reason when it ended here, or null when it runs
     */
    @Nullable
    ReviewStopReason endBeforeStart(long workspaceId, UUID reviewId);

    /**
     * The one question of the claim about what changed around a queued review: {@link #replaceByNewerOccasion}, and when
     * that ends nothing, {@link #endBeforeStart}. It ends exactly the reviews that these two end. So it never ends a
     * person's request, a scheduled review or a trial, and of the review settings only the review scope decides.
     *
     * @return the review's stop reason when it ended here, or null when it runs
     */
    @Nullable
    ReviewStopReason endIfUnwanted(long workspaceId, UUID reviewId);

    /**
     * Ends a review that never started and whose every listed practice is about a hidden person. The review ends as it
     * would end after a run: each listed practice is withheld with {@code ROLE_UNAVAILABLE}, and the review is partial
     * with {@code READINESS_REFUSED}. The caller asked {@link #endIfUnwanted} first and must cancel the job in the same
     * commit.
     *
     * @throws IllegalStateException when the review started, or lists no practice
     */
    void endForHiddenPeople(long workspaceId, UUID reviewId);

    /** Why a review of the item waits for its tool now, or null when it need not wait. */
    @Nullable
    SourceWait sourceWait(long workspaceId, long itemId);

    enum SourceWait {
        /** The tool refuses this server's access to the item, and can accept it again. */
        REFUSED,
        /** The provider paused the access to the tool. The stored work stays readable. */
        PAUSED
    }
}
