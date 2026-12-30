package de.tum.cit.aet.hephaestus.reviews.review;

import java.time.Instant;
import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.jspecify.annotations.Nullable;
import org.springframework.modulith.NamedInterface;

/** The feedback counts that the review pages show. */
@NamedInterface(name = "review", propagate = false)
public interface ReviewFeedbackCounts {
    Overview overview(long workspaceId, Instant from, Instant to, Long[] bucketStarts);

    Map<UUID, FirstTimes> firstTimes(long workspaceId, Collection<UUID> reviewIds);

    Withheld withheldAfterMerge(long workspaceId, Instant from, Instant to);

    @NamedInterface(name = "review", propagate = false)
    record Overview(List<StateCount> states, Map<Long, Integer> reviewsByPractice, List<BucketReview> buckets) {}

    /** A null practice is the whole range. A null state counts distinct reviews across all states. */
    @NamedInterface(name = "review", propagate = false)
    record StateCount(@Nullable Long practiceId, @Nullable String state, int pieces, int reviews) {}

    @NamedInterface(name = "review", propagate = false)
    record PracticeCount(long practiceId, int reviews) {}

    /** One row per review with readable feedback in this bucket. The IDs are for distinct counts only. */
    @NamedInterface(name = "review", propagate = false)
    record BucketReview(int bucket, UUID reviewId, int pieces) {}

    @NamedInterface(name = "review", propagate = false)
    record FirstTimes(
            UUID reviewId,
            @Nullable Instant postedAt,
            @Nullable Instant readAt) {}

    @NamedInterface(name = "review", propagate = false)
    record Withheld(long pieces, long reviews) {}

    @NamedInterface(name = "review", propagate = false)
    record Counts(int ready, int delivered, int unconfirmed, int withheld, int rejected, int replaced, int failed) {}

    /** The feedback of each review, per state. A review without feedback is absent. */
    Map<UUID, Counts> byReview(long workspaceId, Collection<UUID> reviewIds);

    /** The distinct feedback that rests on each result, per state. A result without feedback is absent. */
    Map<UUID, Counts> byResult(long workspaceId, Collection<UUID> resultIds);
}
