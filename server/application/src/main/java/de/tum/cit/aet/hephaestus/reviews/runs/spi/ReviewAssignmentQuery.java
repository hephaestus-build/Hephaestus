package de.tum.cit.aet.hephaestus.reviews.runs.spi;

import de.tum.cit.aet.hephaestus.reviews.checks.spi.RawCheckAccess;
import de.tum.cit.aet.hephaestus.reviews.checks.spi.ReviewStatus;
import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import org.jspecify.annotations.Nullable;

public interface ReviewAssignmentQuery {
    Optional<ReviewAssignmentSnapshot> find(long workspaceId, ReviewAssignmentId assignment);

    /** Reads only the requested practices of one review and item, keyed by practice ID. */
    Map<Long, ReviewAssignmentSnapshot> findForItem(
            long workspaceId, UUID reviewId, long itemId, Collection<Long> practiceIds);

    /** The accounts that the review is about, without those whose practices planning withheld before any job ran. */
    List<Long> people(long workspaceId, UUID reviewId);

    List<ReviewAssignmentId> executable(long workspaceId, UUID reviewId, long itemId);

    /** One review's reviewed item. */
    record ReviewedItem(UUID reviewId, long itemId) {}

    /**
     * A review's recorded state, and its assignments about one developer on one reviewed item. These are
     * recorded states, not a verdict on the work.
     *
     * @param stopReason why the review stopped; {@code null} where it recorded none
     * @param counts {@code null} where one of the item's assignments in the review cannot say whose work it was, so a
     *     count could miss the developer's own, or where none of them names the developer
     */
    record Recorded(
            ReviewStatus status,
            @Nullable ReviewStopReason stopReason,
            @Nullable AssignmentCounts counts) {}

    /** A developer's assignments on one reviewed item of one review, by recorded state. */
    record AssignmentCounts(long total, long judged, long withheld, long pending) {}

    /**
     * The state of each asked review and its assignments about {@code developerId} on the asked item, including those it
     * withheld before any job ran. Each pair is read as a pair: no other item of the review and no other review of the
     * item. A pair whose review is not in the workspace has no entry.
     */
    @RawCheckAccess
    Map<ReviewedItem, Recorded> recorded(long workspaceId, long developerId, Collection<ReviewedItem> reviewed);

    /** Recorded status of the account's own item reviews on work permitted for conversational use. */
    @RawCheckAccess
    Map<ReviewedItem, Recorded> recordedForDeveloper(
            long workspaceId, long developerId, Collection<ReviewedItem> reviewed);
}
