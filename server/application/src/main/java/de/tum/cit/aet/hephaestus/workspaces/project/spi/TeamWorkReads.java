package de.tum.cit.aet.hephaestus.workspaces.project.spi;

import java.time.Instant;
import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.jspecify.annotations.Nullable;

/**
 * What an editor host reads of one team's work, for the account that acts for the team. Work implements it over the
 * team's submissions and the reviews that the account may read. Each read checks the membership again.
 */
public interface TeamWorkReads {
    /** Whether the account may submit for the team now: the same answer a submission would get. */
    boolean admits(long workspaceId, UUID teamId, long accountId);

    /** The team's items with an available version and a source that is not suppressed, newest submission first. */
    List<TeamItem> items(long workspaceId, UUID teamId, long accountId);

    /**
     * The items of {@link #items} with an available version whose submission carried the source key. A key is random, so
     * at most one item matches; a version submitted without a key never does.
     */
    List<TeamItem> itemsWithSource(long workspaceId, UUID teamId, long accountId, UUID sourceKey);

    /** The latest review that the account may read, for each of these items that has one. */
    Map<Long, LatestReview> latestReviews(long workspaceId, UUID teamId, long accountId, Collection<Long> itemIds);

    /** A team item, with its newest version that can still be read. */
    record TeamItem(
            long itemId,
            String kind,
            @Nullable String title,
            UUID newestVersionId,
            int newestSequence,
            Instant newestSubmittedAt) {}

    /**
     * @param versionId the submitted version that the review read
     * @param sequence the number of that version in its item
     * @param status the review's status name
     * @param evidenceAvailable false once that version has ended
     * @param requestedAt when the review was asked for
     */
    record LatestReview(
            UUID reviewId,
            UUID versionId,
            int sequence,
            String status,
            boolean evidenceAvailable,
            Instant requestedAt) {}
}
