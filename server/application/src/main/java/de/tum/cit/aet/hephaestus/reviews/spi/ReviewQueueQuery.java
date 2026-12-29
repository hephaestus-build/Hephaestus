package de.tum.cit.aet.hephaestus.reviews.spi;

import java.time.Instant;
import java.util.List;
import java.util.Set;
import java.util.UUID;

public interface ReviewQueueQuery {
    /**
     * The counts cover every job. The head and the oldest wait cover only the jobs of {@code readableReviewIds},
     * because a job's place in line bounds when it became available (ADR 0125 decision 14).
     */
    ReviewQueueSnapshot queue(long workspaceId, Instant asOf, int headLimit, Set<UUID> readableReviewIds);

    /** Eligible jobs in dispatch order, restricted to this reader before taking the limit. */
    List<ReviewQueueJob> nextJobs(long workspaceId, Instant asOf, Set<UUID> readableReviewIds, int limit);
}
