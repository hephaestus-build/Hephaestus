package de.tum.cit.aet.hephaestus.reviews.spi;

import java.time.Instant;
import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;

public interface ReviewRuntimeQuery {
    Optional<ReviewRuntimeSnapshot> runtime(long workspaceId, UUID reviewId);

    /** Each review's jobs counted by status, for many reviews in one read; a review without jobs is absent. */
    Map<UUID, Map<ReviewJobStatus, Long>> jobCounts(long workspaceId, Collection<UUID> reviewIds);

    Set<UUID> activeJobIds(long workspaceId, UUID reviewId);

    Set<UUID> unsettledJobIds(long workspaceId, UUID reviewId);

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

    /** Eligible jobs in dispatch order, restricted to this reader before taking the limit. */
    List<ReviewQueueJob> nextJobs(long workspaceId, Instant asOf, Set<UUID> readableReviewIds, int limit);

    ReviewTimingSnapshot timing(long workspaceId, Instant from, Instant to, Instant longWaitThreshold);
}
