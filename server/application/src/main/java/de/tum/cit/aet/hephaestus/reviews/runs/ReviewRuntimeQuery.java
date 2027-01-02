package de.tum.cit.aet.hephaestus.reviews.runs;

import de.tum.cit.aet.hephaestus.reviews.runs.spi.ReviewJobStatus;
import de.tum.cit.aet.hephaestus.reviews.runs.spi.ReviewQueueSnapshot;
import de.tum.cit.aet.hephaestus.reviews.runs.spi.ReviewTimingSnapshot;
import java.time.Instant;
import java.util.Collection;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

public interface ReviewRuntimeQuery {
    /** Each review's runs counted by status, for many reviews in one read; a review without runs is absent. */
    Map<UUID, Map<ReviewJobStatus, Long>> jobCounts(long workspaceId, Collection<UUID> reviewIds);

    /** The runs of the review that have not ended. */
    Set<UUID> activeJobIds(long workspaceId, UUID reviewId);

    ReviewUsageSnapshot usage(long workspaceId, UUID reviewId);

    /**
     * Retained canonical usage for the requested reviews. An absent entry means no ledger rows
     * remain for that review, not measured zero usage. Totals belong to the whole review.
     */
    Map<UUID, ReviewUsageSnapshot> usageByReview(long workspaceId, Set<UUID> reviewIds);

    /**
     * The counts cover every job. The head and the oldest wait cover only the jobs of {@code readableReviewIds},
     * because a job's place in line bounds when it became available (ADR 0125 decision 14).
     */
    ReviewQueueSnapshot queue(long workspaceId, Instant asOf, int headLimit, Set<UUID> readableReviewIds);

    ReviewTimingSnapshot timing(long workspaceId, Instant from, Instant to, Instant longWaitThreshold);
}
