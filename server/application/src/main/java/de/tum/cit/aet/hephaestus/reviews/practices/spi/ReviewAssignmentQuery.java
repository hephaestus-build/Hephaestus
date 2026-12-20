package de.tum.cit.aet.hephaestus.reviews.practices.spi;

import de.tum.cit.aet.hephaestus.work.integration.core.spi.ItemRef;
import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import org.jspecify.annotations.Nullable;

public interface ReviewAssignmentQuery {
    Optional<ReviewAssignmentSnapshot> find(long workspaceId, ReviewAssignmentId assignment);

    /** Reads only the requested practices of one review and item, keyed by practice ID. */
    Map<Long, ReviewAssignmentSnapshot> findForItem(
            long workspaceId, UUID reviewId, long itemId, Collection<Long> practiceIds);

    List<ReviewAssignmentId> executable(long workspaceId, UUID reviewId, long itemId);

    /**
     * Who a retained assignment was about, for history only: the item and the developer its review row names. Unlike
     * {@link #find}, it needs no executable practice version, so a retired practice still has its history.
     *
     * @param developerId the developer the review attributed the item to; {@code null} for a scan, or where the review
     *     attributed it to nobody
     */
    record Retained(
            ReviewAssignmentId id, ItemRef item, @Nullable Long developerId) {}

    /**
     * The retained assignments of one job of a review: those its frozen {@code ids} name or, when it recorded none, those
     * its review bound to {@code jobId}. Returns no assignments if any selected row or item is gone, a recorded key
     * cannot be read, or attribution is unreadable. A partial selection never stands for a complete run.
     */
    List<Retained> retained(long workspaceId, UUID reviewId, UUID jobId, Collection<ReviewAssignmentId> ids);

    /** One retained run to attribute: a job of a review and the assignments its input froze. */
    record RetainedRun(UUID reviewId, UUID jobId, Collection<ReviewAssignmentId> ids) {}

    /**
     * What one read of many runs can say about each.
     *
     * @param byJob the attributed runs' assignments, keyed by job id. A run that {@link #retained} would leave
     *     unattributed has no assignments here either
     * @param teamJobs the jobs of project teams' reviews. Such a run is about no single developer, so it is never
     *     attributed, and a reader of one person's runs leaves it out without calling its list incomplete
     */
    record RetainedRuns(Map<UUID, List<Retained>> byJob, Set<UUID> teamJobs) {}

    /** {@link #retained} for many runs of the workspace, read in a fixed number of queries. */
    RetainedRuns retained(long workspaceId, Collection<RetainedRun> runs);

    /** One review's reviewed item. */
    record ReviewedItem(UUID reviewId, long itemId) {}

    /**
     * A review's recorded state, and its assignments about one developer on one reviewed item. These are
     * recorded states, not a verdict on the work.
     *
     * @param stopReason why the review stopped; {@code null} where it recorded none
     * @param counts {@code null} where one of the item's assignments in the review cannot say whose work it was, so a
     *     count could miss the developer's own, or where none of them names the developer; also for a scan
     */
    record Recorded(
            ReviewStatus status,
            @Nullable ReviewStopReason stopReason,
            @Nullable AssignmentCounts counts) {}

    /** A developer's assignments on one reviewed item of one review, by recorded state. */
    record AssignmentCounts(long total, long judged, long reused, long withheld, long pending) {}

    /**
     * The state of each asked review and its assignments about {@code developerId} on the asked item, including those it
     * withheld before any job ran. Each pair is read as a pair: no other item of the review and no other review of the
     * item. A pair whose review is not in the workspace has no entry.
     */
    @RawObservationAccess
    Map<ReviewedItem, Recorded> recorded(long workspaceId, long developerId, Collection<ReviewedItem> reviewed);

    /** Recorded status of the account's own item reviews on work permitted for conversational use. */
    @RawObservationAccess
    Map<ReviewedItem, Recorded> recordedForDeveloper(
            long workspaceId, long developerId, Collection<ReviewedItem> reviewed);
}
